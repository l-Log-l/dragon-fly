package dev.dragonfly.construct;

import dev.dragonfly.DragonFly;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/**
 * Столб, вокруг которого обматывают верёвку: забор, цепь, стержень.
 *
 * @param box  сам столб, без перекладин, от угла клетки
 * @param axis вдоль чего он тянется
 */
public record Post(AABB box, Direction.Axis axis) {
	private static final TagKey<Block> POSTS = TagKey.create(Registries.BLOCK, DragonFly.id("rope_posts"));
	/** Столб не ниже этого — стоячий, даже если вширь он такой же. */
	private static final double UPRIGHT = 0.75;
	/** Ближе этого к концу столба не вяжут: обмотка бы с него свисала. */
	private static final double HEM = 2 / 16.0;

	/** {@code null} — это не столб. */
	public static @Nullable Post of(BlockGetter level, BlockPos cell) {
		BlockState state = level.getBlockState(cell);
		if (!state.is(POSTS) || state.getBlock() instanceof WallBlock && !state.getValue(WallBlock.UP)) {
			return null;
		}
		// у забора в ряду форма с перекладинами, а у одинокого — сам столб
		boolean joins = state.getBlock() instanceof CrossCollisionBlock || state.getBlock() instanceof WallBlock;
		VoxelShape shape = (joins ? state.getBlock().defaultBlockState() : state).getShape(EmptyBlockGetter.INSTANCE, cell);
		if (shape.isEmpty()) {
			return null;
		}
		AABB box = shape.bounds();
		Direction.Axis axis = Direction.Axis.Y;
		if (box.getYsize() < UPRIGHT) {
			axis = box.getXsize() > Math.max(box.getYsize(), box.getZsize()) ? Direction.Axis.X : box.getZsize() > box.getYsize() ? Direction.Axis.Z : axis;
		}
		return new Post(box, axis);
	}

	/** Место на его оси, ближайшее к этому; оба — в мире или во дворе, как и клетка. */
	Vec3 nearest(BlockPos cell, Vec3 to) {
		Vec3 zero = Vec3.atLowerCornerOf(cell);
		double low = box.min(axis) + HEM, high = box.max(axis) - HEM;
		return zero.add(box.getCenter().with(axis, low < high ? Math.clamp(to.subtract(zero).get(axis), low, high) : (low + high) / 2));
	}
}
