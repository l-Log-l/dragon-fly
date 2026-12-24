package dev.dragonfly.client;

import dev.dragonfly.construct.Selection;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

/**
 * Ищет постройку, на которую смотрит игрок, понемногу за тик, и помнит найденное, пока он смотрит на неё же.
 *
 * @param <T> что по найденным блокам посчитать в фоне
 */
final class Scout<T> {
	/** Столько блоков осматривать за тик: четверть миллисекунды на тысячу. */
	private static final int PACE = 4096;
	/** Столько тиков верить найденному: постройку могли изменить. */
	private static final int REFRESH = 10;

	/** @param tooMany блоков больше, чем можно, и найдены не все */
	record Found<T>(LongOpenHashSet blocks, boolean tooMany, T more) {
	}

	private final Function<LongOpenHashSet, T> count;
	/** С какого блока искали: сам он может и остаться. */
	private @Nullable BlockPos start;
	private @Nullable Selection growing;
	private @Nullable CompletableFuture<Found<T>> counting;
	private @Nullable Found<T> found;
	private int age;

	Scout(Function<LongOpenHashSet, T> count) {
		this.count = count;
	}

	void forget() {
		growing = null;
		counting = null;
		found = null;
	}

	/** Ищет дальше. {@code null} — ещё не нашёл, или искать тут нечего. */
	@Nullable Found<T> look(ClientLevel level, BlockPos aimed, int most) {
		if (found != null && !aimed.equals(start) && !found.blocks.contains(aimed.asLong())) {
			forget();
		}
		if (counting != null && counting.isDone()) {
			found = counting.join();
			counting = null;
			age = 0;
		}
		if (growing == null && counting == null && (found == null || ++age > REFRESH)) {
			start = aimed.immutable();
			growing = new Selection(level, start, most);
		}
		if (growing != null) {
			growing.grow(PACE);
			if (growing.done()) {
				Selection whole = growing;
				growing = null;
				if (whole.blocks().isEmpty()) {
					found = null;
				} else {
					counting = CompletableFuture.supplyAsync(() -> new Found<>(whole.blocks(), whole.tooMany(), count.apply(whole.blocks())), Util.backgroundExecutor());
				}
			}
		}
		return found;
	}
}
