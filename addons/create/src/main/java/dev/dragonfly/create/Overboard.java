package dev.dragonfly.create;

import dev.dragonfly.api.Construct;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * За бортом. Бур, комбайн, размещатель, труба и шланг берутся за клетку перед собой, а у края корабля это клетка двора, и там всегда пусто. Настоящий сосед —
 * то, что сейчас на этом месте в мире: земля, вода или другой корабль. И наоборот: перед буром, который стоит на земле, может остановиться корабль.
 */
public final class Overboard {
	private static final double SPECK = 1e-3;

	private Overboard() {
	}

	/** Клетка, за которую браться: сама {@code cell}, а если она пуста — та, что сейчас на том же месте. */
	public static BlockPos at(Level level, BlockPos cell) {
		if (!level.getBlockState(cell).isAir()) {
			return cell;
		}
		Construct own = Construct.at(level, cell);
		Vec3 place = own == null ? Vec3.atCenterOf(cell) : own.toWorld(cell);
		if (own != null) {
			BlockPos there = BlockPos.containing(place);
			if (level.isLoaded(there) && !level.getBlockState(there).isAir()) {
				return there;
			}
		}
		for (Construct other : Construct.near(level, AABB.ofSize(place, SPECK, SPECK, SPECK))) {
			if (other != own) {
				BlockPos there = BlockPos.containing(other.toYard(place));
				if (!level.getBlockState(there).isAir()) {
					return there;
				}
			}
		}
		return cell;
	}

	/** Это же место, но названное так, как его называют рядом с {@code cell}: на её корабле или в мире. */
	public static Vec3 place(Level level, Vec3 at, BlockPos cell) {
		Construct there = Construct.at(level, cell);
		Vec3 world = Construct.toWorld(level, at);
		return there == null ? world : there.toYard(world);
	}

	/** То же о направлении от механизма {@code self}. */
	public static Vec3 way(Level level, Vec3 way, BlockPos self, BlockPos cell) {
		Construct from = Construct.at(level, self), to = Construct.at(level, cell);
		if (from == to) {
			return way;
		}
		Vec3 world = from == null ? way : from.turnToWorld(way);
		return to == null ? world : to.turnToYard(world);
	}
}
