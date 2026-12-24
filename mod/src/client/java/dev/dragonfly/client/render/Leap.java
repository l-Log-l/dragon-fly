package dev.dragonfly.client.render;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Чей прыжок повторяет клетка, когда по конструкции идёт волна. Полный блок прыгает сам: вверх, а если сверху занято — в открытую
 * сторону, самую далёкую от середины. Неполный движется за тем, на чём держится: ковёр и факел — за палубой, верх двери — за её низом.
 * Иначе палуба, подпрыгнув, проткнула бы ковёр.
 *
 * @param from блок, за которым она движется
 * @param way  номер стороны, куда он прыгает; {@link #NOWHERE} — он зажат со всех сторон
 */
record Leap(BlockPos from, int way) {
	static final int NOWHERE = Direction.values().length;
	/** Дальше опору не ищет, блоков. */
	private static final int CHAIN = 16;

	/** @param box коробка всей конструкции в тех же координатах */
	static Leap of(BlockGetter level, BlockPos pos, AABB box) {
		BlockPos at = pos;
		if (level.getBlockState(pos).liquid()) {
			return new Leap(pos, NOWHERE);
		}
		for (int i = 0; i < CHAIN && !solid(level, at); i++) {
			Direction to = support(level, at, box);
			if (to == null) {
				break;
			}
			at = at.relative(to);
		}
		return new Leap(at, way(level, at, box));
	}

	private static boolean solid(BlockGetter level, BlockPos pos) {
		return level.getBlockState(pos).isSolidRender();
	}

	/** С какой стороны то, на чём держится неполный блок; {@code null} — он сам по себе. */
	private static @Nullable Direction support(BlockGetter level, BlockPos pos, AABB box) {
		if (solid(level, pos.below())) {
			return Direction.DOWN;
		}
		// стена, которая прыгнула бы прямо в него, возьмёт его с собой
		for (Direction side : Direction.Plane.HORIZONTAL) {
			if (solid(level, pos.relative(side)) && way(level, pos.relative(side), box) == side.getOpposite().ordinal()) {
				return side;
			}
		}
		BlockState below = level.getBlockState(pos.below());
		if (!below.isAir() && !below.liquid()) {
			return Direction.DOWN;
		}
		return solid(level, pos.above()) ? Direction.UP : null;
	}

	private static int way(BlockGetter level, BlockPos pos, AABB box) {
		if (!solid(level, pos.above())) {
			return Direction.UP.ordinal();
		}
		Vec3 from = Vec3.atCenterOf(pos).subtract(box.getCenter());
		int best = NOWHERE;
		double most = Double.NEGATIVE_INFINITY;
		for (Direction side : Direction.values()) {
			double far = from.get(side.getAxis()) * side.getAxisDirection().getStep() / (box.max(side.getAxis()) - box.min(side.getAxis()));
			if (far > most && !solid(level, pos.relative(side))) {
				most = far;
				best = side.ordinal();
			}
		}
		return best;
	}
}
