package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.entity.Standing;
import dev.dragonfly.entity.Visit;
import dev.dragonfly.net.StandPayload;
import java.util.Set;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class ServerGamePacketListenerImplMixin implements Standing.Listener {
	@Shadow
	public ServerPlayer player;
	@Shadow
	private double vehicleFirstGoodX;
	@Shadow
	private double vehicleFirstGoodY;
	@Shadow
	private double vehicleFirstGoodZ;
	@Shadow
	private double vehicleLastGoodX;
	@Shadow
	private double vehicleLastGoodY;
	@Shadow
	private double vehicleLastGoodZ;
	@Shadow
	private @Nullable Vec3 awaitingPositionFromClient;

	@Unique
	private @Nullable StandPayload dragonfly$stand;
	@Unique
	private float dragonfly$yaw;

	@Shadow
	public abstract void resetPosition();

	@Override
	public void dragonfly$stand(StandPayload stand) {
		dragonfly$stand = stand;
	}

	@Override
	public void dragonfly$carried(Frame from, Frame to) {
		resetPosition();
		dragonfly$resetVehicle();
		if (awaitingPositionFromClient != null) {
			awaitingPositionFromClient = Ride.moved(player, awaitingPositionFromClient, from, to);
		}
	}

	@Unique
	private void dragonfly$resetVehicle() {
		Entity vehicle = player.getRootVehicle();
		vehicleFirstGoodX = vehicleLastGoodX = vehicle.getX();
		vehicleFirstGoodY = vehicleLastGoodY = vehicle.getY();
		vehicleFirstGoodZ = vehicleLastGoodZ = vehicle.getZ();
	}

	@ModifyVariable(method = "handleMovePlayer", argsOnly = true, at = @At(value = "INVOKE", shift = At.Shift.AFTER, ordinal = 0,
			target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/server/level/ServerLevel;)V"))
	private ServerboundMovePlayerPacket dragonfly$here(ServerboundMovePlayerPacket packet) {
		dragonfly$yaw = packet.getYRot(dragonfly$yaw);
		StandPayload stand = dragonfly$stand;
		dragonfly$stand = null;
		// пока клиент не подтвердил перестановку, он шлёт места, которых уже нет
		return awaitingPositionFromClient == null ? Standing.here(player, packet, dragonfly$yaw, stand) : packet;
	}

	@ModifyVariable(method = "handleMoveVehicle", argsOnly = true, at = @At(value = "INVOKE", shift = At.Shift.AFTER, ordinal = 0,
			target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/server/level/ServerLevel;)V"))
	private ServerboundMoveVehiclePacket dragonfly$vehicleHere(ServerboundMoveVehiclePacket packet) {
		StandPayload stand = dragonfly$stand;
		dragonfly$stand = null;
		return awaitingPositionFromClient == null ? Standing.here(player, packet, stand, this::dragonfly$resetVehicle) : packet;
	}

	/** Бросок летит туда, куда игрок смотрел: корабль с тех пор мог повернуться. */
	@ModifyVariable(method = "handleUseItem", argsOnly = true, at = @At(value = "INVOKE", shift = At.Shift.AFTER, ordinal = 0,
			target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/server/level/ServerLevel;)V"))
	private ServerboundUseItemPacket dragonfly$aimHere(ServerboundUseItemPacket packet) {
		StandPayload stand = dragonfly$stand;
		dragonfly$stand = null;
		return Standing.here(player, packet, stand);
	}

	/** К рамке на корабле игрок ходит в гости, как и к блоку. */
	@WrapOperation(method = "handleInteract", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/network/protocol/game/ServerboundInteractPacket;dispatch(Lnet/minecraft/network/protocol/game/ServerboundInteractPacket$Handler;)V"))
	private void dragonfly$visit(ServerboundInteractPacket packet, ServerboundInteractPacket.Handler handler, Operation<Void> original, @Local Entity target) {
		try (Visit visit = Visit.reach(player, target.blockPosition())) {
			original.call(packet, handler);
		}
	}

	/** Куда бы ни отправили игрока, во двор он не попадёт: только в мир, туда, где этот блок видно. */
	@ModifyVariable(method = "teleport(Lnet/minecraft/world/entity/PositionMoveRotation;Ljava/util/Set;)V", at = @At("HEAD"), argsOnly = true)
	private PositionMoveRotation dragonfly$notToYard(PositionMoveRotation to) {
		Visit visit = Visit.of(player);
		if (visit != null) {
			visit.close();
		}
		Vec3 at = to.position();
		Construct construct = Constructs.at(player.level(), at.x, at.z);
		return construct == null ? to : new PositionMoveRotation(construct.toWorld(at), to.deltaMovement(), to.yRot(), to.xRot());
	}

	/** Сервер переставляет игрока сам: клиент должен знать, от какой конструкции отсчитано место в пакете. */
	@Inject(method = "teleport(Lnet/minecraft/world/entity/PositionMoveRotation;Ljava/util/Set;)V", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;send(Lnet/minecraft/network/protocol/Packet;)V"))
	private void dragonfly$placed(PositionMoveRotation destination, Set<Relative> relatives, CallbackInfo info) {
		// погибшего уже сменил новый, а этот пакет — тому
		if (!player.isRemoved()) {
			ServerConstructs.of(player.level()).placed(player);
		}
	}

	/** Стоящий на конструкции не висит в воздухе, и за полёт его выгонять не за что. */
	@Inject(method = "noBlocksAround", at = @At("RETURN"), cancellable = true)
	private void dragonfly$constructsAround(Entity entity, CallbackInfoReturnable<Boolean> result) {
		if (result.getReturnValue() && Constructs.of(entity.level()).touches(entity.getBoundingBox().inflate(0.0625).expandTowards(0, -0.55, 0))) {
			result.setReturnValue(false);
		}
	}
}
