package dev.dragonfly.construct;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Quaterniond;
import org.jspecify.annotations.Nullable;

/**
 * Узел: где именно верёвка держится за блок и как.
 *
 * @param at точка — в мире или во дворе, как и сама клетка
 */
public record Knot(BlockPos cell, Vec3 at, Kind kind) {
	/** Как верёвка держится. */
	public enum Kind {
		/** За место в мире или за руку. */
		AIR,
		/** На грани: свой же блок верёвка огибает, как любой другой. */
		FACE,
		/** Внутри блока: наружу она выходит прямо сквозь него. */
		CORE,
		/** Вокруг {@link Post столба}. */
		POST;

		/** Проходит ли верёвка сквозь блок, за который держится. */
		boolean fast() {
			return this == CORE || this == POST;
		}
	}

	/** Узел на грани отстоит от неё на половину толщины верёвки и ещё на волосок: иначе его теснил бы собственный блок. */
	private static final double OFF = 5 / 64.0;
	/** Глубже этого внутри блока — уже не на его грани. */
	private static final double DEEP = 1 / 8.0;
	/** Ближе этого к краю клетки узла не вяжут: он вылез бы на соседа. */
	private static final double HEM = 2 / 16.0;

	Anchor anchor() {
		return Anchor.of(cell, at, new Quaterniond(), kind == Kind.AIR);
	}

	/** Узел там, где щёлкнули. {@code null} — вязать не за что: трава, вода, вывеска. */
	static @Nullable Knot click(Level level, BlockHitResult hit) {
		BlockPos cell = hit.getBlockPos();
		Vec3 at = Constructs.beside(level, hit.getLocation(), Vec3.atCenterOf(cell));
		Post post = Post.of(level, cell);
		if (post != null) {
			return new Knot(cell, post.nearest(cell, at), Kind.POST);
		}
		List<AABB> boxes = shape(level, cell).toAabbs();
		if (boxes.isEmpty()) {
			return null;
		}
		Vec3 zero = Vec3.atLowerCornerOf(cell), from = at.subtract(zero);
		if (hit.isInside()) {
			return new Knot(cell, zero.add(surface(boxes, from)), Kind.FACE);
		}
		Direction side = hit.getDirection();
		for (Direction.Axis axis : Direction.Axis.values()) {
			from = axis == side.getAxis() ? from : from.with(axis, Math.clamp(from.get(axis), HEM, 1 - HEM));
		}
		return new Knot(cell, zero.add(from.relative(side, OFF)), Kind.FACE);
	}

	/** Узел там, где велит мод. */
	static Knot hook(Level level, Spot spot) {
		if (spot.pos() == null) {
			Vec3 at = Constructs.toWorld(level, spot.at());
			return new Knot(BlockPos.containing(at), at, Kind.AIR);
		}
		BlockPos cell = spot.pos();
		Vec3 zero = Vec3.atLowerCornerOf(cell), from = Constructs.beside(level, spot.at(), Vec3.atCenterOf(cell)).subtract(zero);
		Post post = Post.of(level, cell);
		if (post != null && post.box().contains(from)) {
			return new Knot(cell, post.nearest(cell, zero.add(from)), Kind.POST);
		}
		List<AABB> boxes = shape(level, cell).toAabbs();
		if (deep(boxes, from)) {
			return new Knot(cell, zero.add(from), Kind.CORE);
		}
		// у самой грани — на неё, а поодаль от блока — ровно там, где велели
		return new Knot(cell, zero.add(beside(boxes, from) ? surface(boxes, from) : from), Kind.FACE);
	}

	/**
	 * Он же после того, как блок сменил форму: открыли дверь, надстроили плиту. {@code null} — держаться больше не за что.
	 *
	 * @param was прежняя форма
	 */
	@Nullable Knot again(Level level, VoxelShape was) {
		Post post = kind == Kind.POST ? Post.of(level, cell) : null;
		if (post != null) {
			return new Knot(cell, post.nearest(cell, at), kind);
		}
		Vec3 zero = Vec3.atLowerCornerOf(cell), from = at.subtract(zero);
		List<AABB> boxes = shape(level, cell).toAabbs();
		if (kind == Kind.CORE && deep(boxes, from) || kind == Kind.FACE && !beside(was.toAabbs(), from)) {
			return this;
		}
		return boxes.isEmpty() ? null : new Knot(cell, zero.add(surface(boxes, from)), Kind.FACE);
	}

	/** За что в этой клетке можно держаться: то же, обо что стукаются. */
	static VoxelShape shape(Level level, BlockPos cell) {
		return level.getBlockState(cell).getCollisionShape(level, cell);
	}

	private static boolean inside(List<AABB> boxes, Vec3 at) {
		return boxes.stream().anyMatch(box -> box.contains(at));
	}

	private static boolean deep(List<AABB> boxes, Vec3 at) {
		return inside(boxes, at) && surface(boxes, at).distanceTo(at) > DEEP + OFF;
	}

	/** Внутри ли формы это место или у самой её грани. */
	private static boolean beside(List<AABB> boxes, Vec3 at) {
		return !boxes.isEmpty() && (inside(boxes, at) || surface(boxes, at).distanceTo(at) <= OFF + 1e-6);
	}

	/** Ближайшее к этому место снаружи формы, в {@link #OFF} от её грани. Все числа — от угла клетки. */
	private static Vec3 surface(List<AABB> boxes, Vec3 from) {
		Vec3 best = null;
		for (AABB box : boxes) {
			for (Direction side : Direction.values()) {
				Vec3 on = new Vec3(Math.clamp(from.x, box.minX, box.maxX), Math.clamp(from.y, box.minY, box.maxY), Math.clamp(from.z, box.minZ, box.maxZ));
				boolean far = side.getAxisDirection() == Direction.AxisDirection.POSITIVE;
				on = on.with(side.getAxis(), far ? box.max(side.getAxis()) + OFF : box.min(side.getAxis()) - OFF);
				if ((best == null || on.distanceToSqr(from) < best.distanceToSqr(from)) && !inside(boxes, on)) {
					best = on;
				}
			}
		}
		return best == null ? from : best;
	}
}
