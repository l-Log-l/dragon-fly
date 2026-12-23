package dev.dragonfly.entity;

import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Rooms;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InsideBlockEffectApplier;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/** Блоки конструкций, внутри которых побывало существо: паутина, огонь, портал, нажимная плита. Правила — игры, а путь — среди блоков двора. */
public final class Touch {
	/** Насколько игра сжимает существо, прежде чем смотреть, что оно задело. */
	private static final double SKIN = 1e-5;
	/** Длиннее этого путь за тик не просматривается: только его конец. */
	private static final double LONG = 16;
	/** Эффекты блоков, задетых одновременно, игра складывает. Одновременно — это в одну шестнадцатую пути. */
	private static final int STEPS = 16, FIRST = 1000;

	/** @param fluid жидкость, если задета она; {@code null} — нет */
	private record Met(BlockPos pos, BlockState state, double when, boolean solid, @Nullable FluidState fluid) {
	}

	private Touch() {
	}

	/** @param from,to путь существа за тик; второе — где оно сейчас */
	public static void blocks(Entity entity, Vec3 from, Vec3 to, InsideBlockEffectApplier.StepBasedCollector effects) {
		Level level = entity.level();
		AABB end = entity.getBoundingBox().move(to.subtract(entity.position())).deflate(SKIN);
		Vec3 way = to.subtract(from);
		if (way.lengthSqr() > LONG * LONG) {
			way = Vec3.ZERO;
		}
		AABB start = end.move(way.scale(-1));
		for (Construct construct : Constructs.of(level).near(Figure.room(start.minmax(end)))) {
			Direction up = Figure.up(construct, entity);
			AABB there = Figure.of(construct, end, up);
			List<Met> met = met(entity, construct, Figure.of(construct, start, up), construct.frame().turnIn(way), end.minY);
			if (met.isEmpty()) {
				continue;
			}
			met.sort(Comparator.comparingDouble(Met::when));
			try (Visit visit = Visit.stand(entity, construct)) {
				for (Met one : met) {
					if (!entity.isAlive()) {
						return;
					}
					effects.advanceStep(FIRST + (int) (one.when * STEPS));
					if (one.solid) {
						one.state.entityInside(level, one.pos, entity, effects, there.intersects(new AABB(one.pos)));
						entity.onInsideBlock(one.state);
					}
					if (one.fluid != null) {
						one.fluid.entityInside(level, one.pos, entity, effects);
					}
				}
			}
		}
	}

	/** @param sole высота подошвы в мире: вода в отсеке стоит ровно, как бы он ни накренился */
	private static List<Met> met(Entity entity, Construct construct, AABB start, Vec3 way, double sole) {
		Level level = entity.level();
		AABB space = start.minmax(start.move(way)), box = construct.box().move(construct.zero);
		List<Met> met = new ArrayList<>();
		if (!space.intersects(box)) {
			return met;
		}
		space = space.intersect(box);
		BlockPos low = BlockPos.containing(space.minX, space.minY, space.minZ);
		BlockPos high = new BlockPos(Mth.ceil(space.maxX) - 1, Mth.ceil(space.maxY) - 1, Mth.ceil(space.maxZ) - 1);
		for (BlockPos at : BlockPos.betweenClosed(low, high)) {
			BlockState state = level.getBlockState(at);
			Rooms.Fill fill = construct.rooms().fill(construct.room(at));
			if (state.isAir() && fill == null) {
				continue;
			}
			BlockPos pos = at.immutable();
			VoxelShape shape = state.getEntityInsideCollisionShape(level, pos, entity);
			double solid = shape == Shapes.block() ? meets(start, way, new AABB(pos)) : first(start, way, shape.toAabbs(), pos);
			FluidState fluid = state.getFluidState();
			AABB full = fluid.getAABB(level, pos);
			double wet = full == null ? Double.NaN : meets(start, way, full);
			if (Double.isNaN(wet) && fill != null && construct.surface(fill) > sole) {
				fluid = fill.fluid().defaultFluidState();
				wet = meets(start, way, new AABB(pos));
			}
			if (!Double.isNaN(solid) || !Double.isNaN(wet)) {
				met.add(new Met(pos, state, Double.isNaN(solid) ? wet : solid, !Double.isNaN(solid), Double.isNaN(wet) ? null : fluid));
			}
		}
		return met;
	}

	private static double first(AABB start, Vec3 way, List<AABB> boxes, BlockPos at) {
		double first = Double.NaN;
		for (AABB box : boxes) {
			double when = meets(start, way, box.move(at));
			first = Double.isNaN(first) || when < first ? when : first;
		}
		return first;
	}

	/** Когда коробка, идущая по {@code way}, впервые заденет стоящую: доля пути; {@code NaN} — никогда. */
	private static double meets(AABB start, Vec3 way, AABB still) {
		double enter = 0, exit = 1;
		for (Direction.Axis axis : Direction.Axis.VALUES) {
			double by = way.get(axis), near = still.min(axis) - start.max(axis), far = still.max(axis) - start.min(axis);
			if (by == 0) {
				if (near >= 0 || far <= 0) {
					return Double.NaN;
				}
				continue;
			}
			enter = Math.max(enter, Math.min(near / by, far / by));
			exit = Math.min(exit, Math.max(near / by, far / by));
		}
		return enter < exit ? enter : Double.NaN;
	}
}
