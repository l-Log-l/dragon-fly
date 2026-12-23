package dev.dragonfly.construct;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** Номера тел: поколение в старших 32 битах, место в младших. Место служит много раз, номер — никогда, даже в другом измерении. */
final class Handles {
	private static final AtomicInteger GENERATION = new AtomicInteger();

	private final IntArrayList free = new IntArrayList();
	private int places;

	long next() {
		int place = free.isEmpty() ? places++ : free.popInt();
		return (long) GENERATION.incrementAndGet() << 32 | place;
	}

	void release(long handle) {
		free.push((int) handle);
	}
}
