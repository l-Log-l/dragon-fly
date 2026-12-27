package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Berth;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Visit;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerList.class)
abstract class PlayerListMixin {
	@Shadow
	@Final
	private MinecraftServer server;

	/** Выходил он с корабля — туда и вернётся, где бы тот ни был. */
	@Inject(method = "placeNewPlayer", at = @At("HEAD"))
	private void dragonfly$aboard(Connection connection, ServerPlayer player, CommonListenerCookie cookie, CallbackInfo info) {
		Berth.board(player);
	}

	/** Возродился на корабле — и сразу едет с ним: пока у игрока грузится мир, корабль из-под него не уплывёт. */
	@Inject(method = "respawn", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;teleport(DDDFF)V"))
	private void dragonfly$wokeAboard(ServerPlayer dead, boolean keep, Entity.RemovalReason reason, CallbackInfoReturnable<ServerPlayer> result, @Local(ordinal = 1) ServerPlayer player) {
		if (dead.level() == player.level()) {
			ServerConstructs.of(player.level()).revived(dead, player);
		} else {
			ServerConstructs.of(dead.level()).left(dead);
		}
		ServerConstructs.of(player.level()).placed(player);
	}

	/** Звук, дым или крышка сундука — во дворе, а слышать и видеть их должны те, кто рядом с конструкцией. Место в пакете остаётся во дворе: где это сейчас, знает клиент. */
	@WrapMethod(method = "broadcast")
	private void dragonfly$aroundConstruct(@Nullable Player except, double x, double y, double z, double range, ResourceKey<Level> dimension, Packet<?> packet, Operation<Void> original) {
		ServerLevel level = server.getLevel(dimension);
		if (level == null) {
			original.call(except, x, y, z, range, dimension, packet);
			return;
		}
		Vec3 at = Constructs.toWorld(level, new Vec3(x, y, z));
		Visit.outside(level, () -> original.call(except, at.x, at.y, at.z, range, dimension, packet));
	}
}
