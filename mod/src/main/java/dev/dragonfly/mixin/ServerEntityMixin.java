package dev.dragonfly.mixin;

import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Ride;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.VecDeltaCodec;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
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
	@Shadow
	@Final
	private VecDeltaCodec positionCodec;
	@Shadow
	@Final
	private ServerEntity.Synchronizer synchronizer;

	/** Новому зрителю игра говорит место из прошлой рассылки, а корабль с тех пор ушёл: сначала место рассылается заново. */
	@Inject(method = "addPairing", at = @At("HEAD"))
	private void dragonfly$whereNow(ServerPlayer player, CallbackInfo info) {
		Vec3 now = entity.trackingPosition();
		if (Ride.host(entity) != null && !positionCodec.getBase().equals(now)) {
			synchronizer.sendToTrackingPlayersFiltered(ClientboundEntityPositionSyncPacket.of(entity), other -> other != player);
			positionCodec.setBase(now);
		}
	}

	/** Игрок увидел существо: следом он узнаёт, с какой конструкцией оно едет. */
	@Inject(method = "addPairing", at = @At("TAIL"))
	private void dragonfly$tellRide(ServerPlayer player, CallbackInfo info) {
		ServerConstructs.of(player.level()).tellRide(entity, player, true);
	}
}
