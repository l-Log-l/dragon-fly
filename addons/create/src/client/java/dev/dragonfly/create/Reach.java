package dev.dragonfly.create;

import dev.dragonfly.api.Construct;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;

/** Где рядом с постройкой корабля то, что рядом с игроком. */
public final class Reach {
	private Reach() {
	}

	/** Эта же коробка мира, но там, где стоит та: во дворе её корабля. */
	public static AABB beside(AABB contraption, AABB around) {
		Minecraft mc = Minecraft.getInstance();
		Construct ship = mc.level == null ? null : Construct.at(mc.level, BlockPos.containing(contraption.getCenter()));
		return ship == null ? around : ship.toYard(around);
	}
}
