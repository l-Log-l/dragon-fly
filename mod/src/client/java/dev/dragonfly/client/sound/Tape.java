package dev.dragonfly.client.sound;

import java.util.Random;

/** Дорожка, на которой из записей собирают один звук. */
final class Tape {
	/** Отсчётов в секунду: обычно и там, где верха нет вовсе. Первых ровно втрое больше. */
	static final int RATE = 48000, DEEP = 16000;
	/** Скорость звука, блоков в секунду. */
	static final double SOUND = 340;

	final float[] data;
	final int rate;
	/** Докуда на ней что-то есть. */
	private int end;

	Tape(double seconds) {
		this(seconds, RATE);
	}

	Tape(double seconds, int rate) {
		this.rate = rate;
		data = new float[(int) (seconds * rate)];
	}

	double seconds() {
		return end / (double) rate;
	}

	int end() {
		return end;
	}

	// запись

	void add(Take take, double speed, double at, double gain) {
		add(take, Take.EDGE, take.data.length - Take.EDGE, speed, at, gain);
	}

	void add(Take.Grain grain, double speed, double at, double gain) {
		add(grain.take(), grain.from(), grain.to(), speed, at, gain * grain.gain());
	}

	/**
	 * Кладёт кусок записи.
	 *
	 * @param speed во сколько раз быстрее: медленнее — и ниже, и длиннее, как у такой же вещи, но больше
	 * @param at    когда, с
	 */
	private void add(Take take, int from, int to, double speed, double at, double gain) {
		double step = speed * take.rate / rate;
		int start = (int) (at * rate), count = Math.min((int) ((to - from - 1) / step), data.length - start);
		int rises = from > Take.EDGE ? Math.min(rate / 1500, count / 4) : 0, falls = to < take.data.length - Take.EDGE ? count / 4 : 0;
		for (int i = 0; i < rises; i++) {
			data[start + i] += (float) (take.at(from + i * step) * gain * (i + 1) / rises);
		}
		// место в записи считают целыми: так вдвое быстрее
		float[] in = take.data;
		long place = (long) ((from + rises * step) * (1L << 32)), next = (long) (step * (1L << 32));
		float loud = (float) gain;
		for (int i = start + rises; i < start + count - falls; i++, place += next) {
			int whole = (int) (place >> 32);
			float part = (int) (place >>> 8 & 0xffffff) * 0x1p-24f, a = in[whole - 1], b = in[whole], c = in[whole + 1], d = in[whole + 2];
			data[i] += loud * (b + 0.5f * part * (c - a + part * (2 * a - 5 * b + 4 * c - d + part * (3 * (b - c) + d - a))));
		}
		for (int i = count - falls; i < count; i++) {
			data[start + i] += (float) (take.at(from + i * step) * gain * (count - i) / falls);
		}
		end = Math.max(end, start + count);
	}

	/** Подмешивает другую дорожку, такую же или втрое реже. */
	void add(Tape other, double at, double gain) {
		int start = (int) (at * rate), more = rate / other.rate, count = Math.min(other.end * more, data.length - start);
		float loud = (float) gain;
		if (more == 1) {
			for (int i = 0; i < count; i++) {
				data[start + i] += other.data[i] * loud;
			}
		} else {
			for (int i = 0; i < count; i++) {
				int whole = i / more;
				float a = other.data[whole], b = whole + 1 < other.end ? other.data[whole + 1] : 0;
				data[start + i] += (a + (b - a) * (i % more) / more) * loud;
			}
		}
		end = Math.max(end, start + count);
	}

	void add(float[] other) {
		int count = Math.min(other.length, data.length);
		for (int i = 0; i < count; i++) {
			data[i] += other[i];
		}
		end = Math.max(end, count);
	}

	// обработка

	/** Срезает всё, что выше стольких герц. */
	Tape low(double hertz) {
		Biquad.low(hertz, rate).run(data, 0, end);
		return this;
	}

	/** Срезает всё, что ниже стольких герц. */
	Tape high(double hertz) {
		Biquad.high(hertz, rate).run(data, 0, end);
		return this;
	}

	/**
	 * Чуть меняет окраску, каждый раз по-своему: так от одной и той же записи не остаётся чувства, что её играют снова и снова
	 * (J. Fagerström, S. Schlecht, V. Välimäki, «One-to-Many Conversion for Percussive Samples», DAFx-21).
	 */
	Tape vary(Random random, double much) {
		int grid = rate * 3 / 1000 / 8;
		int[] later = new int[8];
		float[] gains = new float[8];
		for (int i = 0; i < 8; i++) {
			later[i] = 1 + i * grid + random.nextInt(grid);
			gains[i] = (float) (much * (random.nextBoolean() ? 1 : -1) * (0.5 + 1.5 * random.nextDouble()) * Math.exp(-2.3 * i / 8));
		}
		end = Math.min(end + 8 * grid, data.length);
		for (int i = end - 1; i > 0; i--) {
			float sum = data[i];
			for (int j = 0; j < 8 && later[j] <= i; j++) {
				sum += gains[j] * data[i - later[j]];
			}
			data[i] = sum;
		}
		return this;
	}

	/** Размывает: отвечает не точка, а целый склон, и отовсюду понемногу. */
	Tape smear(Random random) {
		Tape own = new Tape(data.length / (double) rate, rate);
		for (int i = 0; i < 10; i++) {
			own.add(this, 0.045 * i * i / 81.0 * (0.7 + 0.3 * random.nextDouble()), (random.nextBoolean() ? 0.45 : -0.45) * Math.exp(-0.12 * i));
		}
		System.arraycopy(own.data, 0, data, 0, own.end);
		end = own.end;
		return this;
	}

	/** Перегружает, как перегружается ухо: пики сминаются, а тело звука становится плотнее. */
	Tape drive(double much) {
		float peak = (float) peak(), scale = (float) much / Math.max(peak, 1e-9f);
		for (int i = 0; i < end; i++) {
			data[i] = bend(data[i] * scale) * peak;
		}
		return this;
	}

	/** Почти гиперболический тангенс, но вдесятеро дешевле: у края он ложится на единицу. */
	private static float bend(float x) {
		x = Math.max(-3, Math.min(x, 3));
		return x * (27 + x * x) / (27 + 9 * x * x);
	}

	/** Затихает: с этого места сила падает в {@code e} раз за столько секунд. */
	Tape fade(double from, double seconds) {
		double keep = Math.exp(-1 / (seconds * rate)), gain = 1;
		for (int i = (int) (from * rate); i < end; i++) {
			data[i] *= (float) (gain *= keep);
		}
		return this;
	}

	/** Начинается не сразу, а набирает силу за столько секунд. */
	Tape swell(double seconds) {
		int count = Math.min((int) (seconds * rate), end);
		for (int i = 0; i < count; i++) {
			double part = (i + 1.0) / count;
			data[i] *= (float) (0.25 + 0.75 * part);
		}
		return this;
	}

	double peak() {
		float most = 0;
		for (int i = 0; i < end; i++) {
			most = Math.max(most, Math.abs(data[i]));
		}
		return most;
	}

	/** Громкость самых громких пятидесяти миллисекунд. Полной тишины не бывает: на громкость делят. */
	double level() {
		return loudest(data);
	}

	/** То же, но так, как слышит ухо: басы ему кажутся тише. */
	double loud() {
		float[] heard = new float[end];
		double keep = Math.exp(-2 * Math.PI * 130 / rate), low = 0;
		for (int i = 0; i < end; i++) {
			low += (1 - keep) * (data[i] - low);
			heard[i] = (float) (data[i] - low);
		}
		return loudest(heard);
	}

	private double loudest(float[] data) {
		int wide = rate / 20;
		double sum = 0, most = 0;
		for (int i = 0; i < end; i++) {
			sum += data[i] * data[i] - (i >= wide ? data[i - wide] * data[i - wide] : 0);
			most = Math.max(most, sum);
		}
		return Math.sqrt(most / wide) + 1e-9;
	}

	/** Доводит до готового вида и смягчает пики, которые в запись не помещаются. */
	short[] master() {
		int tail = Math.min(rate / 50, end / 4);
		for (int i = end - tail; i < end; i++) {
			data[i] *= (end - i) / (float) tail;
		}
		short[] out = new short[end];
		for (int i = 0; i < end; i++) {
			float value = data[i], high = Math.abs(value);
			if (high > 0.6f) {
				value = Math.signum(value) * (0.6f + 0.38f * bend((high - 0.6f) / 0.38f));
			}
			out[i] = (short) (value * 32767);
		}
		return out;
	}
}
