package dev.dragonfly.mixin;

import dev.dragonfly.construct.ServerConstructs;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerEntity.class)
abstract class ServerEntityMixin {
	@Shadow
	@Final
	private Entity entity;

	/** Игрок увидел существо: следом он узнаёт, с какой конструкцией оно едет. */
	@Inject(method = "addPairing", at = @At("TAIL"))
	private void dragonfly$tellRide(ServerPlayer player, CallbackInfo info) {
		ServerConstructs.of(player.level()).tellRide(entity, player, true);
	}
}
