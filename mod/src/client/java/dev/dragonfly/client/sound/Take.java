package dev.dragonfly.client.sound;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Запись, из которой собирают звуки: один канал, без тишины по краям, все одной громкости. Она сама режется на зёрна —
 * отдельные стуки и щелчки, из которых состоит: так из короткой записи получается сколько угодно непохожих осыпей
 * (S. Siddiq, «Morphing of Granular Sounds», DAFx-15).
 */
final class Take {
	/** Столько нулей по краям: крайние точки тоже надо с чем-то сглаживать. */
	static final int EDGE = 4;
	/** Тише этой доли самого громкого места — уже тишина: в начале и в конце. */
	private static final double BEGINS = 0.03, ENDS = 0.004;
	/** Громкость записи меряют по самым громким стольким миллисекундам. */
	private static final int LOUD = 20;
	/** Зёрен из одной записи не больше, тише такой доли самого громкого места их не берут, длиннее стольких миллисекунд не режут. */
	private static final int GRAINS = 14, LONG = 90;
	private static final double FAINT = 0.05;

	/** Один стук из записи. {@code gain} делает все зёрна одинаково громкими. */
	record Grain(Take take, int from, int to, double gain, double bright) {
	}

	final float[] data;
	final double rate;
	/** Середина спектра, Гц: звонкая запись или глухая. */
	final double bright;
	final List<Grain> grains;

	private Take(float[] data, double rate) {
		this.data = data;
		this.rate = rate;
		bright = bright(EDGE, data.length - EDGE);
		grains = cut();
	}

	/** @return {@code null}, если в записи только тишина */
	static @Nullable Take of(float[] raw, double rate) {
		int hop = (int) (rate / 1000);
		double mean = 0;
		for (float value : raw) {
			mean += value / raw.length;
		}
		for (int i = 0; i < raw.length; i++) {
			raw[i] -= (float) mean;
		}
		double[] level = level(raw, 0, raw.length, hop);
		double top = 0;
		for (double value : level) {
			top = Math.max(top, value);
		}
		if (level.length < 8 || top < 1e-4) {
			return null;
		}
		int first = 0, last = level.length - 1;
		while (level[first] < BEGINS * top) {
			first++;
		}
		while (level[last] < ENDS * top) {
			last--;
		}
		int from = Math.max(first - 1, 0) * hop, count = Math.min((last + 3) * hop, raw.length) - from;
		double gain = 1 / loudest(level, LOUD);
		float[] data = new float[count + 2 * EDGE];
		int rises = hop / 2, falls = Math.min(8 * hop, count / 3);
		for (int i = 0; i < count; i++) {
			data[EDGE + i] = (float) (raw[from + i] * gain * Math.min(1, (i + 1.0) / rises) * Math.min(1, (count - i) / (double) falls));
		}
		return new Take(data, rate);
	}

	/** Что в записи между отсчётами (сглаживание Эрмита). */
	double at(double place) {
		int whole = (int) place;
		double part = place - whole, a = data[whole - 1], b = data[whole], c = data[whole + 1], d = data[whole + 2];
		return b + 0.5 * part * (c - a + part * (2 * a - 5 * b + 4 * c - d + part * (3 * (b - c) + d - a)));
	}

	/** Громкость по окнам. */
	private static double[] level(float[] data, int from, int to, int hop) {
		double[] level = new double[(to - from) / hop];
		for (int i = 0; i < level.length; i++) {
			double sum = 0;
			for (int j = from + i * hop; j < from + (i + 1) * hop; j++) {
				sum += data[j] * data[j];
			}
			level[i] = Math.sqrt(sum / hop);
		}
		return level;
	}

	private static double loudest(double[] level, int wide) {
		wide = Math.min(wide, level.length);
		double sum = 0, most = 0;
		for (int i = 0; i < level.length; i++) {
			sum += level[i] * level[i] - (i >= wide ? level[i - wide] * level[i - wide] : 0);
			most = Math.max(most, sum);
		}
		return Math.sqrt(most / wide);
	}

	/** Насколько круто идёт волна: та же середина спектра, но без разложения на частоты. */
	private double bright(int from, int to) {
		double steep = 0, all = 1e-12;
		for (int i = from; i < to; i++) {
			double step = data[i + 1] - data[i];
			steep += step * step;
			all += data[i] * data[i];
		}
		return rate / (2 * Math.PI) * Math.sqrt(steep / all);
	}

	/** Самый громкий стук вырезают от спада до спада, потом следующий по громкости — пока остаётся что резать. */
	private List<Grain> cut() {
		int hop = (int) (rate / 1000);
		double[] rough = level(data, EDGE, data.length - EDGE, hop), level = new double[rough.length];
		double top = 0;
		for (int i = 0; i < level.length; i++) {
			level[i] = (rough[Math.max(i - 1, 0)] + rough[i] + rough[Math.min(i + 1, level.length - 1)]) / 3;
			top = Math.max(top, level[i]);
		}
		boolean[] used = new boolean[level.length];
		List<Grain> found = new ArrayList<>();
		while (found.size() < GRAINS) {
			int peak = -1;
			for (int i = 0; i < level.length; i++) {
				peak = !used[i] && (peak < 0 || level[i] > level[peak]) ? i : peak;
			}
			if (peak < 0 || level[peak] < FAINT * top) {
				break;
			}
			int from = peak, to = peak, lowest = peak;
			while (from > 0 && peak - from < 8 && !used[from - 1] && level[from - 1] < 1.05 * level[from] && level[from] > 0.08 * level[peak]) {
				from--;
			}
			while (to + 1 < level.length && to - peak < LONG && !used[to + 1] && level[to] > 0.03 * level[peak]) {
				to++;
				lowest = level[to] < level[lowest] ? to : lowest;
				if (level[to] > 1.5 * level[lowest] && level[to] > 0.12 * level[peak]) {
					to = lowest;
					break;
				}
			}
			java.util.Arrays.fill(used, from, to + 1, true);
			int start = EDGE + from * hop, end = EDGE + (to + 1) * hop;
			if (to - from >= 3) {
				double[] own = java.util.Arrays.copyOfRange(rough, from, to + 1);
				found.add(new Grain(this, start, end, 1 / loudest(own, 5), bright(start, end)));
			}
		}
		return found;
	}
}
