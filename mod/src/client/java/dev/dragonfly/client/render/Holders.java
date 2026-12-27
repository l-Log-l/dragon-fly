package dev.dragonfly.client.render;

import java.util.ArrayList;
import java.util.List;

/** Кто держит секцию мира и с каких пор. */
public final class Holders {
	/** Дольше этого подряд её не держат, тиков: там, где корабли собирают один за другим, она бы замерла насовсем. */
	private static final int MOST = 100;

	private final List<Swap> all = new ArrayList<>();
	private final double since;

	public Holders(double now) {
		since = now;
	}

	/** @return {@code false} — её держат слишком давно */
	public boolean add(Swap swap, double now) {
		return now - since < MOST && all.add(swap);
	}

	/** @return отпустили ли её теперь все */
	public boolean remove(Swap swap) {
		return all.remove(swap) && all.isEmpty();
	}
}
