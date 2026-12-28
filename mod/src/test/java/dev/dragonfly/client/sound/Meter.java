package dev.dragonfly.client.sound;

import java.util.Arrays;

/** Чем меряют звук в проверках: сам компьютер его не слышит. */
final class Meter {
	private static final Fourier WHOLE = new Fourier(1 << 16), SHORT = new Fourier(1 << 12);
	/** Высоту ухо различает на отрезке примерно в столько отсчётов. */
	private static final int WINDOW = Tape.RATE * 6 / 100;

	private Meter() {
	}

	/** Середина спектра, Гц. */
	static double bright(Tape tape) {
		double steep = 0, all = 0;
		for (int i = 1; i < tape.end(); i++) {
			double step = tape.data[i] - tape.data[i - 1];
			steep += step * step;
			all += tape.data[i] * tape.data[i];
		}
		return Tape.RATE / (2 * Math.PI) * Math.sqrt(steep / all);
	}

	/** На сколько децибел самая громкая частота выше соседних, в половине октавы вокруг. У шума — около десяти, у колокольчика — больше сотни. */
	static double peak(Tape tape) {
		float[] re = new float[WHOLE.size], im = new float[WHOLE.size];
		int count = Math.min(tape.end(), WHOLE.size);
		for (int i = 0; i < count; i++) {
			re[i] = (float) (tape.data[i] * (0.5 - 0.5 * Math.cos(2 * Math.PI * i / count)));
		}
		WHOLE.run(re, im);
		double hertz = Tape.RATE / (double) WHOLE.size;
		double[] sum = new double[WHOLE.size / 2 + 1], power = new double[WHOLE.size / 2];
		for (int i = 0; i < power.length; i++) {
			sum[i + 1] = sum[i] + re[i] * re[i] + im[i] * im[i];
		}
		int half = (int) (4 / hertz);
		for (int i = half; i < power.length - half; i++) {
			power[i] = sum[i + half + 1] - sum[i - half];
		}
		double most = 0;
		for (double middle = 120; middle < 11000; middle *= Math.pow(2, 1 / 6.0)) {
			double[] near = Arrays.copyOfRange(power, (int) (middle * Math.pow(2, -0.25) / hertz), (int) (middle * Math.pow(2, 0.25) / hertz));
			Arrays.sort(near);
			most = Math.max(most, 10 * Math.log10(near[near.length - 1] / near[near.length / 2]));
		}
		return most;
	}

	/** Насколько точно звук повторяет сам себя через равные промежутки — от 50 до 2000 раз в секунду. Единица — чистая нота. */
	static double repeats(Tape tape) {
		double most = 0, loud = tape.level();
		for (int from = 0; from + WINDOW <= tape.end(); from += WINDOW / 2) {
			float[] re = new float[SHORT.size], im = new float[SHORT.size];
			double mean = 0, sum = 0;
			for (int i = 0; i < WINDOW; i++) {
				mean += tape.data[from + i] / WINDOW;
			}
			for (int i = 0; i < WINDOW; i++) {
				re[i] = (float) (tape.data[from + i] - mean);
				sum += re[i] * re[i];
			}
			if (Math.sqrt(sum / WINDOW) < 0.1 * loud) {
				continue;
			}
			SHORT.run(re, im);
			for (int i = 0; i < re.length; i++) {
				re[i] = re[i] * re[i] + im[i] * im[i];
				im[i] = 0;
			}
			SHORT.back(re, im);
			int later = 1;
			while (later < WINDOW && re[later] > 0) {
				later++;
			}
			for (later = Math.max(later, Tape.RATE / 2000); later < Tape.RATE / 50; later++) {
				most = Math.max(most, re[later] / re[0] / (1 - later / (double) WINDOW));
			}
		}
		return most;
	}

	/** Тот же звук, в который подмешана нота: {@code part} — какая она часть его громкости. */
	static Tape sung(Tape tape, double hertz, double part) {
		float[] note = new float[tape.end()];
		double its = 0, all = 0;
		for (int i = 0; i < note.length; i++) {
			note[i] = (float) (Math.sin(2 * Math.PI * hertz * i / Tape.RATE) * Math.exp(-i / (0.12 * Tape.RATE)));
			its += note[i] * note[i];
			all += tape.data[i] * tape.data[i];
		}
		for (int i = 0; i < note.length; i++) {
			note[i] *= (float) (part * Math.sqrt(all / its));
		}
		Tape own = new Tape(tape.data.length / (double) Tape.RATE);
		own.add(tape, 0, 1);
		own.add(note);
		return own;
	}
}
