package dev.dragonfly.client.settings;

import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

/** Деления ползунка у целого числа: на узком промежутке — ровный шаг, на широком — 1, 2, 5, 10, 20, 50… Края и обычное есть всегда. */
record Stops(int[] all) {
	private static final int NARROW = 1000, MANY = 100;

	static Stops of(int least, int most, int usual) {
		TreeSet<Integer> all = new TreeSet<>(List.of(least, most, usual));
		long wide = (long) most - least;
		if (wide <= NARROW) {
			int step = wide <= MANY ? 1 : wide <= 2 * MANY ? 2 : wide <= 5 * MANY ? 5 : 10;
			for (int value = Math.ceilDiv(least, step) * step; value <= most; value += step) {
				all.add(value);
			}
		} else {
			if (least < 0 && most > 0) {
				all.add(0);
			}
			for (long ten = 1; ten <= Integer.MAX_VALUE; ten *= 10) {
				for (long value : new long[] {ten, 2 * ten, 5 * ten}) {
					if (value >= least && value <= most) {
						all.add((int) value);
					}
					if (-value >= least && -value <= most) {
						all.add((int) -value);
					}
				}
			}
		}
		return new Stops(all.stream().mapToInt(Integer::intValue).toArray());
	}

	int last() {
		return all.length - 1;
	}

	/** Где на ползунке это число; вписанное от руки бывает и между делениями. */
	double at(int value) {
		int found = Arrays.binarySearch(all, value);
		if (found >= 0 || all.length == 1) {
			return Math.max(found, 0);
		}
		int above = Math.clamp(-found - 1, 1, last());
		return above - 1 + ((double) value - all[above - 1]) / ((double) all[above] - all[above - 1]);
	}
}
