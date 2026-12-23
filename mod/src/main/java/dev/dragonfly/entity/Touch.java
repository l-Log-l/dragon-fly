package dev.dragonfly.entity;

import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.construct.Overlap;
import dev.dragonfly.construct.Rooms;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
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

/** Блоки конструкций, внутри которых побывало существо: паутина, огонь, портал, нажимная плита. Правила — игры, проверка — повёрнутая. */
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
		for (Construct construct : Constructs.of(level).near(start.minmax(end))) {
			List<Met> met = met(entity, construct, start, way);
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
						boolean precise = Overlap.touches(construct.frame(), end, new AABB(one.pos.subtract(construct.zero)));
						one.state.entityInside(level, one.pos, entity, effects, precise);
						entity.onInsideBlock(one.state);
					}
					if (one.fluid != null) {
						one.fluid.entityInside(level, one.pos, entity, effects);
					}
				}
			}
		}
	}

	private static List<Met> met(Entity entity, Construct construct, AABB start, Vec3 way) {
		Level level = entity.level();
		Frame frame = construct.frame();
		AABB space = frame.in(start.minmax(start.move(way))), box = construct.box();
		List<Met> met = new ArrayList<>();
		if (!space.intersects(box)) {
			return met;
		}
		space = space.intersect(box);
		BlockPos low = BlockPos.containing(space.minX, space.minY, space.minZ);
		BlockPos high = new BlockPos(Mth.ceil(space.maxX) - 1, Mth.ceil(space.maxY) - 1, Mth.ceil(space.maxZ) - 1);
		for (BlockPos at : BlockPos.betweenClosed(low, high)) {
			BlockPos pos = at.offset(construct.zero);
			BlockState state = level.getBlockState(pos);
			Rooms.Fill fill = construct.rooms().fill(construct.room(pos));
			if (state.isAir() && fill == null) {
				continue;
			}
			VoxelShape shape = state.getEntityInsideCollisionShape(level, pos, entity);
			double solid = shape == Shapes.block() ? Overlap.meets(frame, start, way, new AABB(at)) : first(frame, start, way, shape.toAabbs(), at);
			FluidState fluid = state.getFluidState();
			AABB full = fluid.getAABB(level, pos);
			double wet = full == null ? Double.NaN : Overlap.meets(frame, start, way, full.move(construct.zero.multiply(-1)));
			if (Double.isNaN(wet) && fill != null && construct.surface(fill) > start.minY + way.y) {
				fluid = fill.fluid().defaultFluidState();
				wet = Overlap.meets(frame, start, way, new AABB(at));
			}
			if (!Double.isNaN(solid) || !Double.isNaN(wet)) {
				met.add(new Met(pos, state, Double.isNaN(solid) ? wet : solid, !Double.isNaN(solid), Double.isNaN(wet) ? null : fluid));
			}
		}
		return met;
	}

	private static double first(Frame frame, AABB start, Vec3 way, List<AABB> boxes, BlockPos at) {
		double first = Double.NaN;
		for (AABB box : boxes) {
			double when = Overlap.meets(frame, start, way, box.move(at));
			first = Double.isNaN(first) || when < first ? when : first;
		}
		return first;
	}
}
