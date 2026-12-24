package dev.dragonfly.client.sound;

import java.util.Arrays;
import java.util.Random;

/**
 * Чем отвечает на звук место, где он прозвучал: сначала отдельные эхо от стен и склонов, потом общий отзвук. Поздний отзвук
 * по своей природе — затухающий шум: столько в нём отражений (J.-D. Polack, 1988). Так он здесь и сделан, поэтому не звенит
 * ни одной нотой, как звенят отзвуки из линий задержки.
 */
final class Room {
	/** Верха в отражённом звуке нет, и считать его хватает втрое реже. */
	private static final int RATE = Tape.DEEP;
	/** Долгому удару и короткому стуку. */
	private static final Fourier LONG = new Fourier(1 << 16), SHORT = new Fourier(1 << 14);
	/** Выше стольких герц в нём уже ничего нет. */
	private static final double TOP = 5500;

	private final Fourier fourier;
	/** Дольше стольких секунд не отвечает: иначе конец отзвука наложился бы на начало звука. */
	private final double longest;
	private final float[] re, im;
	/** Сколько секунд оно отвечает. */
	final double lasts;

	/**
	 * Что отвечает место: этого достаточно, чтобы посчитать отзвук.
	 *
	 * @param later  на сколько секунд опаздывает каждое эхо
	 * @param echoes во сколько раз оно тише самого звука
	 * @param size   сколько блоков в среднем от стены до стены
	 * @param fades  за сколько секунд отзвук слабеет в тысячу раз
	 * @param late   насколько он тише самого звука
	 */
	record Echo(double[] later, double[] echoes, double size, double fades, double late) {
		static final Echo NONE = new Echo(new double[0], new double[0], 8, 1, 0.3);
	}

	/** @param rings отвечает долго */
	Room(Echo echo, boolean rings, Random random) {
		fourier = rings ? LONG : SHORT;
		longest = rings ? 2.4 : 0.45;
		re = new float[fourier.size];
		im = new float[fourier.size];
		double[] later = echo.later, echoes = echo.echoes;
		double fades = echo.fades, late = echo.late;
		double last = 0;
		for (int i = 0; i < later.length; i++) {
			if (later[i] < longest - 0.01) {
				// отражает не точка, а кусок стены: щелчок возвращается чуть размытым и глухим
				int at = (int) (later[i] * RATE), wide = 3 + random.nextInt(6);
				double sum = 0;
				for (int j = 0; j < wide; j++) {
					sum += Math.sin(Math.PI * (j + 0.5) / wide);
				}
				for (int j = 0; j < wide; j++) {
					re[at + j] += (float) (echoes[i] * Math.sin(Math.PI * (j + 0.5) / wide) / sum);
				}
				last = Math.max(last, later[i] + 0.02);
			}
		}
		if (late > 1e-3 && fades > 0.05) {
			int from = (int) (Math.clamp(echo.size, 1.5, 40) / Tape.SOUND * RATE), until = (int) (Math.min(longest, 1.1 * fades) * RATE);
			double gain = late / Math.sqrt(fades * RATE / 13.8), low = 0, lower = 0, keep = Math.exp(-6.9 / (fades * RATE)), fade = 1, soak = 0;
			for (int i = 0; i < until && from + i < re.length; i++) {
				if (i % 32 == 0) {
					// чем дольше звук бродит между стенами, тем он глуше
					soak = 1 - Math.exp(-2 * Math.PI * (350 + 6500 * Math.pow(fade, 0.45)) / RATE);
				}
				low += soak * (random.nextGaussian() - low);
				lower += soak * (low - lower);
				re[from + i] += (float) (gain * lower * (fade *= keep) * Math.min(1, i / (0.4 * from + 1)));
			}
			last = Math.max(last, (from + until) / (double) RATE);
		}
		lasts = last;
		fourier.run(re, im);
	}

	/** Добавляет к двум дорожкам отзвук. Обе считаются за один раз: одна — действительная часть, другая — мнимая. */
	void ring(Tape one, Tape other) {
		float[] a = less(one), b = less(other);
		fourier.run(a, b);
		for (int i = 0; i < fourier.size; i++) {
			float x = a[i] * re[i] - b[i] * im[i];
			b[i] = a[i] * im[i] + b[i] * re[i];
			a[i] = x;
		}
		fourier.back(a, b);
		more(one, a);
		more(other, b);
	}

	private float[] less(Tape tape) {
		float[] out = new float[fourier.size];
		int less = tape.rate / RATE, most = (int) (fourier.size - longest * RATE), count = Math.min(tape.end() / less, most), falls = count < most ? 1 : RATE / 20;
		float[] smooth = Arrays.copyOf(tape.data, tape.end());
		if (less > 1) {
			Biquad.low(TOP, tape.rate).run(smooth, 0, smooth.length);
		}
		for (int i = 0; i < count; i++) {
			float sum = 0;
			for (int j = 0; j < less; j++) {
				sum += smooth[less * i + j];
			}
			out[i] = sum / less * Math.min(1, (count - i) / (float) falls);
		}
		return out;
	}

	private void more(Tape tape, float[] wet) {
		int more = tape.rate / RATE, count = Math.min((int) ((tape.seconds() + lasts) * RATE), Math.min(tape.data.length / more, wet.length - 1));
		float[] out = new float[more * count];
		for (int i = 0; i < count; i++) {
			for (int j = 0; j < more; j++) {
				out[more * i + j] = wet[i] + (wet[i + 1] - wet[i]) * j / more;
			}
		}
		if (more > 1) {
			Biquad.low(TOP, tape.rate).run(out, 0, out.length);
		}
		tape.add(out);
	}
}
