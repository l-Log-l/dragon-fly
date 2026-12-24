package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.client.Whereabouts;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Sight;
import dev.dragonfly.entity.Visit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.Packet;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Клиент делает то же, что сделает сервер, только сразу. Значит, и в гости к блоку игрок ходит у обоих. */
@Mixin(MultiPlayerGameMode.class)
abstract class MultiPlayerGameModeMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	/** За границей мира не тронуть и блоки корабля. */
	@ModifyArg(method = {"startDestroyBlock", "continueDestroyBlock", "useItemOn"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/border/WorldBorder;isWithinBounds(Lnet/minecraft/core/BlockPos;)Z"))
	private BlockPos dragonfly$beyondBorder(BlockPos pos) {
		return Constructs.place(minecraft.level, pos);
	}

	@WrapMethod(method = "useItemOn")
	private InteractionResult dragonfly$use(LocalPlayer player, InteractionHand hand, BlockHitResult hit, Operation<InteractionResult> original) {
		try (Visit visit = Visit.reach(player, hit.getBlockPos())) {
			return original.call(player, hand, Sight.inYard(player.level(), hit));
		}
	}

	@WrapMethod(method = "startDestroyBlock")
	private boolean dragonfly$dig(BlockPos pos, Direction side, Operation<Boolean> original) {
		try (Visit visit = Visit.reach(minecraft.player, pos)) {
			return original.call(pos, side);
		}
	}

	@WrapMethod(method = "continueDestroyBlock")
	private boolean dragonfly$digOn(BlockPos pos, Direction side, Operation<Boolean> original) {
		try (Visit visit = Visit.reach(minecraft.player, pos)) {
			return original.call(pos, side);
		}
	}

	@WrapMethod(method = "destroyBlock")
	private boolean dragonfly$destroy(BlockPos pos, Operation<Boolean> original) {
		try (Visit visit = Visit.reach(minecraft.player, pos)) {
			return original.call(pos);
		}
	}

	// рамки и другие жители двора

	@WrapMethod(method = "interactAt")
	private InteractionResult dragonfly$touch(Player player, Entity entity, EntityHitResult hit, InteractionHand hand, Operation<InteractionResult> original) {
		Construct construct = Constructs.at(player.level(), entity.blockPosition());
		try (Visit visit = Visit.reach(player, entity.blockPosition())) {
			return original.call(player, entity, construct == null ? hit : new EntityHitResult(entity, construct.toYard(hit.getLocation())), hand);
		}
	}

	@WrapMethod(method = "interact")
	private InteractionResult dragonfly$interact(Player player, Entity entity, InteractionHand hand, Operation<InteractionResult> original) {
		try (Visit visit = Visit.reach(player, entity.blockPosition())) {
			return original.call(player, entity, hand);
		}
	}

	@WrapMethod(method = "attack")
	private void dragonfly$attack(Player player, Entity entity, Operation<Void> original) {
		try (Visit visit = Visit.reach(player, entity.blockPosition())) {
			original.call(player, entity);
		}
	}

	@WrapOperation(method = "startPrediction", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientPacketListener;send(Lnet/minecraft/network/protocol/Packet;)V"))
	private void dragonfly$whereabouts(ClientPacketListener connection, Packet<?> packet, Operation<Void> original) {
		Whereabouts.before(packet);
		original.call(connection, packet);
	}
}
