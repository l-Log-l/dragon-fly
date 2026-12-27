package dev.dragonfly.client.render;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;

/** Все {@link Swap подмены} этого мира. */
public final class Swaps implements Iterable<Swap> {
	private final List<Swap> all = new ArrayList<>();
	/** Они же по секциям мира, которые задевают: спрашивают о них при каждой смене блока, а собрать могли сотню конструкций сразу. */
	private final Long2ObjectOpenHashMap<List<Swap>> bySection = new Long2ObjectOpenHashMap<>();

	public void add(Swap swap) {
		all.add(swap);
		SectionPos.betweenClosedStream(SectionPos.of(swap.box.low()).x(), SectionPos.of(swap.box.low()).y(), SectionPos.of(swap.box.low()).z(),
						SectionPos.of(swap.box.high()).x(), SectionPos.of(swap.box.high()).y(), SectionPos.of(swap.box.high()).z())
				.forEach(at -> bySection.computeIfAbsent(at.asLong(), key -> new ArrayList<>(1)).add(swap));
	}

	@Override
	public Iterator<Swap> iterator() {
		return all.iterator();
	}

	/** В этой клетке мира сменился блок. {@code true} — свет здесь пока останется прежним. */
	public boolean keepsLight(BlockPos pos) {
		for (Swap swap : bySection.getOrDefault(SectionPos.asLong(pos), List.of())) {
			if (swap.keepsLight(pos)) {
				return true;
			}
		}
		return false;
	}

	/** Меняет картинку там, где всё готово. */
	void finish(double now) {
		if (all.removeIf(swap -> swap.finish(now))) {
			bySection.values().removeIf(here -> {
				here.removeIf(Swap::over);
				return here.isEmpty();
			});
		}
	}

	/** Мира больше нет. */
	public void close() {
		all.forEach(Swap::show);
		all.clear();
		bySection.clear();
	}
}
