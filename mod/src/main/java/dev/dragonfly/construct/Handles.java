package dev.dragonfly.construct;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import java.util.concurrent.atomic.AtomicInteger;

/** Номера тел: поколение в старших 32 битах, место в младших. Место служит много раз, номер — никогда, даже в другом измерении. */
public final class Handles {
	private static final AtomicInteger GENERATION = new AtomicInteger();
	/**
	 * Столько тиков освободившееся место пустует. О новой конструкции игроку говорят сразу, а что прежняя села — только к концу тика, и
	 * двух на одном месте его движок не примет.
	 */
	static final int REST = 20;

	private final IntArrayList free = new IntArrayList();
	/** Недавно освободившиеся места по порядку, в старших 32 битах — с какого тика их снова можно занять. */
	private final LongArrayFIFOQueue resting = new LongArrayFIFOQueue();
	private int places, tick;

	public long next() {
		int place = free.isEmpty() ? places++ : free.popInt();
		return (long) GENERATION.incrementAndGet() << 32 | place;
	}

	public void release(long handle) {
		resting.enqueue((long) (tick + REST) << 32 | handle & 0xFFFFFFFFL);
	}

	/** Раз в тик. */
	public void tick() {
		tick++;
		while (!resting.isEmpty() && (int) (resting.firstLong() >> 32) - tick <= 0) {
			free.push((int) resting.dequeueLong());
		}
	}
}
