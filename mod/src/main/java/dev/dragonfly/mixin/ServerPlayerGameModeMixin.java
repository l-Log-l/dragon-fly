package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.construct.Sight;
import dev.dragonfly.entity.Visit;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Пока игрок трогает блок конструкции, он в гостях во дворе. */
@Mixin(ServerPlayerGameMode.class)
abstract class ServerPlayerGameModeMixin {
	@Shadow
	@Final
	protected ServerPlayer player;

	@WrapMethod(method = "useItemOn")
	private InteractionResult dragonfly$use(ServerPlayer player, Level level, ItemStack stack, InteractionHand hand, BlockHitResult hit, Operation<InteractionResult> original) {
		try (Visit visit = Visit.reach(player, hit.getBlockPos())) {
			return original.call(player, level, stack, hand, Sight.inYard(level, hit));
		}
	}

	@WrapMethod(method = "handleBlockBreakAction")
	private void dragonfly$dig(BlockPos pos, ServerboundPlayerActionPacket.Action action, Direction side, int top, int sequence, Operation<Void> original) {
		try (Visit visit = Visit.reach(player, pos)) {
			original.call(pos, action, side, top, sequence);
		}
	}

	@WrapMethod(method = "destroyBlock")
	private boolean dragonfly$destroy(BlockPos pos, Operation<Boolean> original) {
		try (Visit visit = Visit.reach(player, pos)) {
			return original.call(pos);
		}
	}
}
