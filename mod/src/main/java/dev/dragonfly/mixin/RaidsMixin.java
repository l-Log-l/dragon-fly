package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Constructs;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.raid.Raids;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Raids.class)
abstract class RaidsMixin {
	/** Середина деревни, часть которой живёт на корабле. */
	@ModifyExpressionValue(method = "createOrExtendRaid", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/village/poi/PoiRecord;getPos()Lnet/minecraft/core/BlockPos;"))
	private BlockPos dragonfly$inWorld(BlockPos pos, @Local(argsOnly = true) ServerPlayer player) {
		return Constructs.place(player.level(), pos);
	}
}
