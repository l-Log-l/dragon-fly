package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.construct.Shore;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathfindingContext;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(WalkNodeEvaluator.class)
abstract class WalkNodeEvaluatorMixin {
	/** Кому надо на другой конец своей палубы, тот за борт не спрыгнет: ни берега, ни моря для него нет. */
	@WrapOperation(method = "getPathTypeWithinMobBB", at = @At(value = "INVOKE", ordinal = 0,
			target = "Lnet/minecraft/world/level/pathfinder/WalkNodeEvaluator;getPathType(Lnet/minecraft/world/level/pathfinder/PathfindingContext;III)Lnet/minecraft/world/level/pathfinder/PathType;"))
	private PathType dragonfly$aboard(WalkNodeEvaluator self, PathfindingContext context, int x, int y, int z, Operation<PathType> original) {
		return context.level() instanceof Shore shore && shore.overboard(x, y, z) ? PathType.BLOCKED : original.call(self, context, x, y, z);
	}

	/** На какой высоте встанет моб: по ней решают, запрыгнет ли он туда. */
	@ModifyReturnValue(method = "getFloorLevel(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)D", at = @At("RETURN"))
	private static double dragonfly$floor(double plain, BlockGetter level, BlockPos pos) {
		return level instanceof Shore shore ? shore.floor(pos, plain) : plain;
	}
}
