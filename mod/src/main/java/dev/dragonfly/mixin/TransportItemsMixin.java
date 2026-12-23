package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.entity.Course;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.behavior.TransportItemsBetweenContainers;
import org.spongepowered.asm.mixin.Mixin;

/** Медный голем носит вещи из сундука в сундук по всему кораблю. */
@Mixin(TransportItemsBetweenContainers.class)
abstract class TransportItemsMixin {
	@WrapMethod(method = "tick(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/PathfinderMob;J)V")
	private void dragonfly$onDeck(ServerLevel level, PathfinderMob body, long time, Operation<Void> original) {
		Course.among(body, () -> original.call(level, body, time));
	}
}
