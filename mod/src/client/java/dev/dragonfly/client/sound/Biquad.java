package dev.dragonfly.client.sound;

/** Фильтр второго порядка (R. Bristow-Johnson, «Cookbook formulae for audio EQ biquad filter coefficients»). */
final class Biquad {
	private final double b0, b1, b2, a1, a2;

	private Biquad(double b0, double b1, double b2, double a0, double a1, double a2) {
		this.b0 = b0 / a0;
		this.b1 = b1 / a0;
		this.b2 = b2 / a0;
		this.a1 = a1 / a0;
		this.a2 = a2 / a0;
	}

	private static double turn(double hertz, int rate) {
		return 2 * Math.PI * Math.min(hertz, 0.45 * rate) / rate;
	}

	/** Срезает всё, что выше. */
	static Biquad low(double hertz, int rate) {
		double w = turn(hertz, rate), cos = Math.cos(w), alpha = Math.sin(w) / Math.sqrt(2);
		return new Biquad((1 - cos) / 2, 1 - cos, (1 - cos) / 2, 1 + alpha, -2 * cos, 1 - alpha);
	}

	/** Срезает всё, что ниже. */
	static Biquad high(double hertz, int rate) {
		double w = turn(hertz, rate), cos = Math.cos(w), alpha = Math.sin(w) / Math.sqrt(2);
		return new Biquad((1 + cos) / 2, -1 - cos, (1 + cos) / 2, 1 + alpha, -2 * cos, 1 - alpha);
	}

	void run(float[] data, int from, int to) {
		double z1 = 0, z2 = 0;
		for (int i = from; i < to; i++) {
			double in = data[i], out = b0 * in + z1;
			z1 = b1 * in - a1 * out + z2;
			z2 = b2 * in - a2 * out;
			data[i] = (float) out;
		}
	}
}
