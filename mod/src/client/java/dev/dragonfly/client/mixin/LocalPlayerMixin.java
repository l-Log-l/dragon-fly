package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.authlib.GameProfile;
import dev.dragonfly.client.Whereabouts;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Placement;
import dev.dragonfly.entity.Figure;
import dev.dragonfly.entity.Visit;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LocalPlayer.class)
abstract class LocalPlayerMixin extends AbstractClientPlayer {
	@Shadow
	private int autoJumpTime;

	private LocalPlayerMixin(ClientLevel level, GameProfile profile) {
		super(level, profile);
	}

	@WrapOperation(method = {"tick", "sendPosition"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientPacketListener;send(Lnet/minecraft/network/protocol/Packet;)V"))
	private void dragonfly$whereabouts(ClientPacketListener connection, Packet<?> packet, Operation<Void> original) {
		Whereabouts.before(packet);
		original.call(connection, packet);
	}

	/** Блок корабля, который поставили в игрока, вытесняет его так же, как обычный: в сторону, свободную на корабле. */
	@WrapMethod(method = "moveTowardsClosestSpace")
	private void dragonfly$outOfHull(double x, double z, Operation<Void> original) {
		original.call(x, z);
		double asideX = x - getX(), asideZ = z - getZ();
		for (Construct construct : Constructs.of(level()).near(Figure.room(getBoundingBox()))) {
			if (construct.frame().upright() >= Placement.UPRIGHT) {
				try (Visit visit = Visit.stand(this, construct)) {
					original.call(getX() + asideX, getZ() + asideZ);
				}
			}
		}
	}

	/** Автопрыжок видит уступы и на палубе, и на борту, что рядом. */
	@WrapMethod(method = "updateAutoJump")
	private void dragonfly$jumpAboard(float x, float z, Operation<Void> original) {
		original.call(x, z);
		for (Construct construct : Constructs.of(level()).near(Figure.room(getBoundingBox()).inflate(1))) {
			if (autoJumpTime <= 0 && construct.frame().upright() >= Placement.UPRIGHT) {
				Vec3 way = construct.frame().turnIn(new Vec3(x, 0, z));
				try (Visit visit = Visit.stand(this, construct)) {
					original.call((float) way.x, (float) way.z);
				}
			}
		}
	}
}
