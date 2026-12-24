package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Constructs;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BrushableBlock;
import net.minecraft.world.level.block.FallingBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Песок и наковальня держатся на том, что под ними на самом деле, даже если корабль лежит вверх дном. */
@Mixin({FallingBlock.class, BrushableBlock.class})
abstract class FallingBlockMixin {
	@WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;below()Lnet/minecraft/core/BlockPos;"))
	private BlockPos dragonfly$under(BlockPos pos, Operation<BlockPos> original, @Local(argsOnly = true) ServerLevel level) {
		return Constructs.under(level, pos);
	}

	@WrapOperation(method = "animateTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;below()Lnet/minecraft/core/BlockPos;"))
	private BlockPos dragonfly$dustUnder(BlockPos pos, Operation<BlockPos> original, @Local(argsOnly = true) Level level) {
		return Constructs.under(level, pos);
	}
}
