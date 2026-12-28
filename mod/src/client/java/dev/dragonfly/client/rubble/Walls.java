package dev.dragonfly.client.rubble;

import dev.dragonfly.block.Debris;
import dev.dragonfly.block.Materials;
import dev.dragonfly.construct.Hull;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/** Что вокруг летящего: твёрдо ли там, мокро ли и что лежит под ним. */
final class Walls {
	/** Так отвечает {@link #surface}, если вокруг одна порода или если земля далеко внизу. */
	static final double CLOSED = Double.POSITIVE_INFINITY, OPEN = Double.NEGATIVE_INFINITY;

	private final Place place;
	private final BlockPos.MutableBlockPos cell = new BlockPos.MutableBlockPos();
	/** Тело, в которое упёрся последний вопрос {@link #solid}. */
	@Nullable Hull hull;

	Walls(Place place) {
		this.place = place;
	}

	/** Твёрдо ли в этой точке: блок мира это или тела. */
	boolean solid(double x, double y, double z) {
		hull = null;
		cell.set(x, y, z);
		if (fills(place.blocks().getBlockState(cell), x - cell.getX(), y - cell.getY(), z - cell.getZ())) {
			return true;
		}
		for (Hull ship : place.near(x, y, z)) {
			if (ship.bounds().contains(x, y, z) && within(ship, x, y, z)) {
				hull = ship;
				return true;
			}
		}
		return false;
	}

	boolean solid(Vec3 at) {
		return solid(at.x, at.y, at.z);
	}

	/** Блок, в который упёрся последний вопрос {@link #solid}. */
	BlockState hit() {
		return place.blocks().getBlockState(cell);
	}

	/** Есть ли в этой точке блок этого тела. */
	boolean within(Hull ship, double x, double y, double z) {
		Vec3 yard = ship.toYard(x, y, z);
		cell.set(yard.x, yard.y, yard.z);
		return fills(place.blocks().getBlockState(cell), yard.x - cell.getX(), yard.y - cell.getY(), yard.z - cell.getZ());
	}

	private boolean fills(BlockState state, double x, double y, double z) {
		if (state.isAir()) {
			return false;
		}
		VoxelShape shape = state.getCollisionShape(place.blocks(), cell);
		if (shape == Shapes.block()) {
			return true;
		}
		if (shape.isEmpty() || y >= shape.max(Direction.Axis.Y)) {
			return false;
		}
		boolean[] found = {false};
		shape.forAllBoxes((x1, y1, z1, x2, y2, z2) -> found[0] |= x >= x1 && x < x2 && y >= y1 && y < y2 && z >= z1 && z < z2);
		return found[0];
	}

	boolean wet(double x, double y, double z) {
		return place.wet(cell.set(x, y, z), x, y, z);
	}

	/**
	 * На сколько поверхность выше этого места, если идти вдоль {@code up}.
	 *
	 * @param guess где её искать сначала: рядом она почти всегда на той же высоте
	 * @param most  выше стольких блоков не искать
	 */
	double surface(Vec3 from, Vec3 up, double guess, double most) {
		double high = guess;
		if (solidAt(from, up, high)) {
			do {
				if (++high > most) {
					return CLOSED;
				}
			} while (solidAt(from, up, high));
		} else {
			while (!solidAt(from, up, high - 1)) {
				if (--high < -3) {
					return OPEN;
				}
			}
		}
		for (double part = 0.5; part > 0.1; part /= 2) {
			high -= solidAt(from, up, high - part) ? 0 : part;
		}
		return high;
	}

	private boolean solidAt(Vec3 from, Vec3 up, double high) {
		high += 0.05;
		return solid(from.x + up.x * high, from.y + up.y * high, from.z + up.z * high);
	}

	/** Что лежит под этим местом: снег на камне пылит снегом. */
	Crumb under(Vec3 at, Vec3 up, Crumb otherwise) {
		for (double deep = 0.1; deep < 1.7; deep += 0.5) {
			Vec3 lower = at.subtract(up.scale(deep));
			if (solid(lower) && hull != null) {
				return otherwise;
			}
			BlockPos pos = BlockPos.containing(lower);
			BlockState state = place.blocks().getBlockState(pos);
			if (!state.isAir() && !state.liquid() && Materials.debris(state) != Debris.LEAVES) {
				return Crumb.of(place, state, pos);
			}
		}
		return otherwise;
	}
}
