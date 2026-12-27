package dev.dragonfly.construct;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;

/**
 * Кто где в мире. Сеток несколько, каждая вдвое крупнее прошлой, и всякий живёт в той, где он не больше клетки. Клеток у него тогда не
 * больше восьми, а вокруг любого места перебирают одних соседей, сколько бы их ни было в куче.
 */
final class Nests<T extends Nests.Settler> {
	/** Клетка самой мелкой сетки — четыре блока. */
	private static final int FINEST = 2;
	/** Самой крупной хватает на весь мир. */
	private static final int GRIDS = 24;

	interface Settler {
		AABB bounds();

		Spot spot();
	}

	/** Чьё-то место: сетка и клетки в ней, от и до. */
	static final class Spot {
		private int grid = -1, lowX, lowY, lowZ, highX, highY, highZ;
	}

	private static final class Grid<T> {
		final Long2ObjectOpenHashMap<List<T>> cells = new Long2ObjectOpenHashMap<>();
		final List<T> all = new ArrayList<>();
	}

	@SuppressWarnings("unchecked")
	private final Grid<T>[] grids = new Grid[GRIDS];
	/** По биту на сетку, где кто-то есть. */
	private int lived;
	/** Последняя клетка, о которой спрашивали, и кто в ней: об одном месте спрашивают много раз подряд. */
	private long asked;
	private @Nullable List<T> answer;

	/** Звать, когда он появился, сдвинулся или вырос. */
	void settle(T one) {
		AABB box = one.bounds();
		Spot spot = one.spot();
		double size = Math.max(Math.max(box.maxX - box.minX, box.maxY - box.minY), box.maxZ - box.minZ);
		// кувыркаясь, он то шире, то уже: пока прежняя сетка ему не слишком велика, он остаётся в ней
		int grid = spot.grid >= 0 && size <= 1 << FINEST + spot.grid && size > 1 << spot.grid ? spot.grid : 0;
		while (size > 1 << FINEST + grid && grid < GRIDS - 1) {
			grid++;
		}
		int shift = FINEST + grid;
		int lowX = Mth.floor(box.minX) >> shift, lowY = Mth.floor(box.minY) >> shift, lowZ = Mth.floor(box.minZ) >> shift;
		int highX = Mth.floor(box.maxX) >> shift, highY = Mth.floor(box.maxY) >> shift, highZ = Mth.floor(box.maxZ) >> shift;
		if (grid == spot.grid && lowX == spot.lowX && lowY == spot.lowY && lowZ == spot.lowZ && highX == spot.highX && highY == spot.highY && highZ == spot.highZ) {
			return;
		}
		boolean newcomer = grid != spot.grid;
		if (newcomer) {
			leave(one);
		} else {
			clear(one);
		}
		spot.grid = grid;
		spot.lowX = lowX;
		spot.lowY = lowY;
		spot.lowZ = lowZ;
		spot.highX = highX;
		spot.highY = highY;
		spot.highZ = highZ;
		Grid<T> home = grids[grid];
		if (home == null) {
			home = grids[grid] = new Grid<>();
		}
		if (newcomer) {
			home.all.add(one);
			lived |= 1 << grid;
		}
		for (int x = lowX; x <= highX; x++) {
			for (int y = lowY; y <= highY; y++) {
				for (int z = lowZ; z <= highZ; z++) {
					home.cells.computeIfAbsent(BlockPos.asLong(x, y, z), key -> new ArrayList<>(4)).add(one);
				}
			}
		}
		answer = null;
	}

	void leave(T one) {
		Spot spot = one.spot();
		if (spot.grid < 0) {
			return;
		}
		clear(one);
		Grid<T> home = grids[spot.grid];
		home.all.remove(one);
		if (home.all.isEmpty()) {
			lived &= ~(1 << spot.grid);
		}
		spot.grid = -1;
	}

	private void clear(T one) {
		Spot spot = one.spot();
		Long2ObjectOpenHashMap<List<T>> cells = grids[spot.grid].cells;
		for (int x = spot.lowX; x <= spot.highX; x++) {
			for (int y = spot.lowY; y <= spot.highY; y++) {
				for (int z = spot.lowZ; z <= spot.highZ; z++) {
					long key = BlockPos.asLong(x, y, z);
					List<T> here = cells.get(key);
					here.remove(one);
					if (here.isEmpty()) {
						cells.remove(key);
					}
				}
			}
		}
		answer = null;
	}

	/** Все, чью прямую коробку задевает эта, каждого по разу. */
	void near(AABB box, Consumer<T> then) {
		for (int left = lived; left != 0; left &= left - 1) {
			int number = Integer.numberOfTrailingZeros(left), shift = FINEST + number;
			Grid<T> grid = grids[number];
			int lowX = Mth.floor(box.minX) >> shift, lowY = Mth.floor(box.minY) >> shift, lowZ = Mth.floor(box.minZ) >> shift;
			int highX = Mth.floor(box.maxX) >> shift, highY = Mth.floor(box.maxY) >> shift, highZ = Mth.floor(box.maxZ) >> shift;
			// в большую коробку клеток поместится больше, чем там жильцов
			if ((highX - lowX + 1.0) * (highY - lowY + 1.0) * (highZ - lowZ + 1.0) > grid.all.size()) {
				for (T one : grid.all) {
					if (one.bounds().intersects(box)) {
						then.accept(one);
					}
				}
				continue;
			}
			for (int x = lowX; x <= highX; x++) {
				for (int y = lowY; y <= highY; y++) {
					for (int z = lowZ; z <= highZ; z++) {
						List<T> here = grid.cells.get(BlockPos.asLong(x, y, z));
						if (here == null) {
							continue;
						}
						for (T one : here) {
							Spot spot = one.spot();
							// живущего в нескольких клетках называет первая из них
							if (x == Math.max(spot.lowX, lowX) && y == Math.max(spot.lowY, lowY) && z == Math.max(spot.lowZ, lowZ) && one.bounds().intersects(box)) {
								then.accept(one);
							}
						}
					}
				}
			}
		}
	}

	/** Те, внутри чьих коробок может быть эта точка: все они — из одних с ней клеток. */
	List<T> about(double x, double y, double z) {
		if (lived == 0) {
			return Collections.emptyList();
		}
		int cellX = Mth.floor(x), cellY = Mth.floor(y), cellZ = Mth.floor(z);
		long key = BlockPos.asLong(cellX >> FINEST, cellY >> FINEST, cellZ >> FINEST);
		if (answer != null && asked == key) {
			return answer;
		}
		List<T> found = Collections.emptyList();
		boolean own = false;
		for (int left = lived; left != 0; left &= left - 1) {
			int number = Integer.numberOfTrailingZeros(left), shift = FINEST + number;
			List<T> here = grids[number].cells.get(BlockPos.asLong(cellX >> shift, cellY >> shift, cellZ >> shift));
			if (here == null) {
				continue;
			}
			if (found.isEmpty()) {
				found = here;
			} else {
				if (!own) {
					found = new ArrayList<>(found);
					own = true;
				}
				found.addAll(here);
			}
		}
		asked = key;
		answer = found;
		return found;
	}
}
