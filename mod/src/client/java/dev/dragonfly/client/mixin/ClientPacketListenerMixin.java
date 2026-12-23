package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.client.Whereabouts;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.entity.Walking;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Места, которые сервер назначает сам: сел, встал, перенёсся, не туда зашёл. Конструкция у игрока чуть позади той, что на сервере. */
@Mixin(ClientPacketListener.class)
abstract class ClientPacketListenerMixin {
	@ModifyVariable(method = "setValuesFromPositionPacket", at = @At("HEAD"), argsOnly = true)
	private static PositionMoveRotation dragonfly$seen(PositionMoveRotation change, PositionMoveRotation same, Set<Relative> relatives, Entity entity, boolean interpolate) {
		Vec3 target = PositionMoveRotation.calculateAbsolute(PositionMoveRotation.of(entity), change, relatives).position();
		if (interpolate && entity.position().distanceToSqr(target) <= 4096) {
			return change; // плавный ход переведёт место сам
		}
		boolean near = relatives.contains(Relative.X) || relatives.contains(Relative.Y) || relatives.contains(Relative.Z);
		return new PositionMoveRotation(near ? change.position() : Ride.seen(entity, change.position()), change.deltaMovement(),
				relatives.contains(Relative.Y_ROT) ? change.yRot() : Ride.seen(entity, change.yRot()), change.xRot());
	}

	@Inject(method = "setValuesFromPositionPacket", at = @At("RETURN"))
	private static void dragonfly$follow(PositionMoveRotation change, Set<Relative> relatives, Entity entity, boolean interpolate, CallbackInfoReturnable<Boolean> result) {
		Walking walking = result.getReturnValue() ? null : Constructs.of(entity.level()).walking();
		if (walking != null) {
			walking.follow(entity);
		}
	}

	@ModifyExpressionValue(method = "handleMoveVehicle", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/game/ClientboundMoveVehiclePacket;position()Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 dragonfly$vehicleSeen(Vec3 at) {
		return Ride.seen(Minecraft.getInstance().player, at);
	}

	@ModifyExpressionValue(method = "handleMoveVehicle", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/game/ClientboundMoveVehiclePacket;yRot()F"))
	private float dragonfly$vehicleYaw(float yaw) {
		return Ride.seen(Minecraft.getInstance().player, yaw);
	}

	@WrapOperation(method = {"handleMovePlayer", "handleTeleportEntity", "handleMoveVehicle"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/network/Connection;send(Lnet/minecraft/network/protocol/Packet;)V"))
	private void dragonfly$whereabouts(Connection connection, Packet<?> packet, Operation<Void> original) {
		Whereabouts.before(packet);
		original.call(connection, packet);
	}
}
