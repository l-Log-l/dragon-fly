package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.construct.Shore;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(WalkNodeEvaluator.class)
abstract class WalkNodeEvaluatorMixin {
	/** На какой высоте встанет моб: по ней решают, запрыгнет ли он туда. */
	@ModifyReturnValue(method = "getFloorLevel(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)D", at = @At("RETURN"))
	private static double dragonfly$floor(double plain, BlockGetter level, BlockPos pos) {
		return level instanceof Shore shore ? shore.floor(pos, plain) : plain;
	}
}
