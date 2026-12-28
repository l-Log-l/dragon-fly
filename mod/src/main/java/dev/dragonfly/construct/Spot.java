package dev.dragonfly.construct;

import dev.dragonfly.api.physics.Hook;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Крючок, каким его назвал мод. */
public record Spot(@Nullable BlockPos pos, Vec3 at) implements Hook {
	public static Spot of(BlockPos pos, Direction... sides) {
		Vec3 at = Vec3.atCenterOf(pos);
		for (Direction side : sides) {
			at = at.relative(side, 0.5);
		}
		return new Spot(pos.immutable(), at);
	}

	public static Spot of(BlockPos pos, Vec3 at) {
		return new Spot(pos.immutable(), Numbers.finite(at, "место"));
	}

	public static Spot air(Vec3 at) {
		return new Spot(null, Numbers.finite(at, "место"));
	}
}
