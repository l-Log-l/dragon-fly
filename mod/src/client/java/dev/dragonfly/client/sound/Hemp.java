package dev.dragonfly.client.sound;

import java.util.Random;

/**
 * Голос верёвки. Записей скрипа у игры нет, и собирается он так, как рождается: волокно цепляется за соседние, тянется за ними и срывается,
 * а скрип — это сотня таких срывов подряд.
 *
 * <ul><li>Срываются они неровно. Ровный ряд срывов был бы нотой: так поёт дверная петля, а не верёвка.</li>
 * <li>Чем сильнее волокна прижаты, тем дольше держатся, поэтому под тяжестью скрип ниже и реже
 * (K. van den Doel, «Creaking»: шаг срывов растёт с прижимом).</li>
 * <li>Слабых срывов много, а сильных мало — по степенному закону с показателем 5/2. Перед самым обрывом он сползает к 3/2, и громкие трески
 * слышны всё чаще (S. Pradhan, A. Hansen, P. Hemmer, пучок волокон под нагрузкой). Так верёвка предупреждает сама.</li></ul>
 */
final class Hemp {
	private static final double CALM = 2.5, LAST = 1.5;
	/** Сильнее самого слабого срыв бывает не больше чем во столько раз. */
	private static final double MOST = 40;

	/**
	 * Полосы шума, в которых верёвка звучит. Верх у каждой почти втрое выше низа: у полосы у́же середины собственной частоты слышна
	 * высота, и такая уже поёт.
	 */
	private record Band(double low, double high) {
		Tape of(Tape raw, double shift) {
			Tape own = new Tape(raw.data.length / (double) raw.rate, raw.rate);
			own.add(raw, 0, 1);
			return own.high(low * shift).low(high * shift);
		}
	}

	private static final Band BODY = new Band(190, 620), FIBER = new Band(800, 2300), DUST = new Band(2600, 7600);

	private Hemp() {
	}

	private static double about(Random random, double spread) {
		return Math.exp(random.nextGaussian() * spread);
	}

	private static double between(Random random, double from, double to) {
		return from + (to - from) * random.nextDouble();
	}

	/** Во сколько раз этот срыв громче самого слабого. {@code close} — далеко ли до обрыва: 1 — вот-вот. */
	private static double slip(double close, Random random) {
		double power = CALM + (LAST - CALM) * close;
		// энергия — по степенному закону, а громкость — корень из неё
		return Math.sqrt(Math.min(Math.pow(1 - random.nextDouble(), -1 / (power - 1)), MOST));
	}

	/** Один срыв: шум, который тут же гаснет. {@code lasts} — за сколько секунд. */
	private static void snap(float[] raw, int rate, double at, double lasts, double gain, Random random) {
		int start = (int) (at * rate), count = Math.min((int) (5 * lasts * rate), raw.length - start);
		double keep = Math.exp(-1 / (lasts * rate)), loud = gain;
		for (int i = 0; i < count; i++) {
			raw[start + i] += (float) (loud * (2 * random.nextDouble() - 1));
			loud *= keep;
		}
	}

	private static Tape tape(float[] raw) {
		Tape tape = new Tape(raw.length / (double) Tape.RATE);
		tape.add(raw);
		return tape;
	}

	/**
	 * Скрип: под нагрузкой верёвка гнётся у узла или ползёт по брусу.
	 *
	 * @param load  насколько она нагружена, от 0 до 1
	 * @param quick насколько быстро ползёт, от 0 до 1
	 */
	static Tape creak(double load, double quick, Random random) {
		double lasts = between(random, 0.2, 0.55) * (1.15 - 0.45 * quick), step = (0.010 + 0.022 * load) / (0.65 + 0.7 * quick) * about(random, 0.15);
		float[] raw = new float[(int) ((lasts + 0.12) * Tape.RATE)];
		double rises = between(random, 0.15, 0.45), wave = random.nextDouble() * Math.TAU;
		for (double at = 0.002; at < lasts; ) {
			double part = at / lasts;
			// набирает силу, держит её неровно и сходит на нет
			double strong = Math.min(part / rises, 1) * Math.min((1 - part) / 0.35, 1) * (0.8 + 0.2 * Math.sin(wave + 9 * part));
			snap(raw, Tape.RATE, at, (0.0011 + 0.0014 * load) * about(random, 0.35), strong * slip(0, random), random);
			// в середине ползёт быстрее; шаг гуляет вдвое в обе стороны, иначе вышла бы нота
			at += step * between(random, 0.35, 1.9) / (0.75 + 0.5 * Math.sin(Math.PI * part));
		}
		Tape all = tape(raw), own = new Tape(raw.length / (double) Tape.RATE);
		double shift = (1.2 - 0.4 * load) * about(random, 0.1);
		own.add(BODY.of(all, shift), 0, 0.75 + 0.6 * load);
		own.add(FIBER.of(all, shift * about(random, 0.08)), 0, 1);
		own.add(DUST.of(all, 1), 0, 0.3 - 0.12 * load);
		return own;
	}

	/**
	 * Треск: её нагрузили сильнее, чем прежде, и слабые волокна лопаются.
	 *
	 * @param many  сколько тресков
	 * @param close далеко ли до обрыва: 0 — далеко, 1 — вот-вот
	 */
	static Tape crackle(int many, double close, Random random) {
		double lasts = 0.05 + 0.05 * many * (1 - 0.5 * close);
		float[] sharp = new float[(int) ((lasts + 0.15) * Tape.RATE)], dull = new float[sharp.length];
		for (int i = 0; i < many; i++) {
			double at = i == 0 ? 0 : lasts * random.nextDouble(), size = slip(close, random);
			snap(sharp, Tape.RATE, at, 0.0007 * Math.pow(size, 0.5), size, random);
			// за крупным треском вздрагивает и сама верёвка
			snap(dull, Tape.RATE, at, 0.006, 0.12 * Math.pow(size, 1.4), random);
		}
		Tape own = new Tape(sharp.length / (double) Tape.RATE), all = tape(sharp);
		own.add(FIBER.of(all, 1.25 * about(random, 0.1)), 0, 1);
		own.add(DUST.of(all, 1), 0, 0.5);
		own.add(new Band(150, 520).of(tape(dull), 1), 0, 0.8);
		return own;
	}

	/** Рывок: провисшая натянулась разом и вздрогнула. {@code strong} — насколько сильно, от 0 до 1. */
	static Tape jerk(double strong, Random random) {
		float[] raw = new float[(int) (0.45 * Tape.RATE)];
		for (int i = 0; i < 3; i++) {
			snap(raw, Tape.RATE, i * between(random, 0.004, 0.014), 0.012 + 0.02 * strong, i == 0 ? 1 : 0.5, random);
		}
		Tape own = new Tape(0.6), all = tape(raw);
		own.add(new Band(60, 230 - 50 * strong).of(all, about(random, 0.1)), 0, 1.6 + strong);
		own.add(new Band(240, 900).of(all, about(random, 0.1)), 0, 0.5);
		Tape fibers = crackle(3 + (int) (5 * strong), 0.3 * strong, random);
		own.add(fibers, 0.01, 0.5 * own.loud() / fibers.loud());
		return own;
	}

	/**
	 * Обрыв: волокна рвутся всё быстрее, щелчок, и концы со свистом разлетаются.
	 *
	 * @param strong сколько в ней было силы, от 0 до 1
	 * @param torn   порвалась ли она: если её отпустили у самого узла, остаётся один свист
	 */
	static Tape snap(double strong, boolean torn, Random random) {
		Tape own = new Tape(1);
		double at = 0.004;
		if (torn) {
			double tears = 0.05 + 0.09 * strong;
			float[] raw = new float[(int) (0.5 * Tape.RATE)], bang = new float[raw.length], deep = new float[raw.length];
			// чем ближе обрыв, тем чаще: промежутки сжимаются к нему, как шаги перед лавиной
			for (double left = 1; left > 0.02; left *= between(random, 0.62, 0.9)) {
				snap(raw, Tape.RATE, tears * (1 - left), 0.0009, (0.25 + 0.75 * (1 - left)) * slip(1, random), random);
			}
			at += tears;
			snap(bang, Tape.RATE, at, 0.0045, 1, random);
			snap(bang, Tape.RATE, at, 0.028, 0.32, random);
			snap(deep, Tape.RATE, at, 0.03 + 0.03 * strong, 1, random);
			for (int i = 0; i < 9; i++) {
				snap(raw, Tape.RATE, at + 0.02 + 0.2 * random.nextDouble(), 0.0008, 0.5 * slip(0.4, random), random);
			}
			Tape fibers = tape(raw), crack = tape(bang).high(320).low(9500), thud = tape(deep).high(65).low(230);
			own.add(FIBER.of(fibers, 1.3), 0, 0.3);
			own.add(DUST.of(fibers, 1), 0, 0.2);
			own.add(crack, 0, 1);
			own.add(thud, 0, 1.5 + 2.5 * strong);
		}
		// свист: шум в полосе, которая взлетает вместе с концом и опускается, когда он выдохся
		double flies = 0.16 + 0.12 * strong, loud = torn ? own.peak() : 1;
		for (int i = 0; i < 4; i++) {
			double low = 420 * Math.pow(1.75, i), middle = flies * (0.25 + 0.17 * i);
			for (int side = 0; side < 2; side++) {
				float[] air = new float[(int) ((flies + 0.1) * Tape.RATE)];
				double wide = flies * 0.17, when = side == 0 ? middle : 2 * flies * 0.62 - middle + flies * 0.12;
				for (int k = 0; k < air.length; k++) {
					double off = (k / (double) Tape.RATE - when) / wide;
					air[k] = (float) (Math.exp(-off * off) * (2 * random.nextDouble() - 1));
				}
				own.add(tape(air).high(low).low(low * 3.4), at + 0.012, loud * (side == 0 ? 0.1 : 0.06) * (0.4 + 0.6 * strong));
			}
		}
		return own;
	}
}
