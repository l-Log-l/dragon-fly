package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.construct.Shore;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathTypeCache;
import net.minecraft.world.level.pathfinder.PathfindingContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(PathfindingContext.class)
abstract class PathfindingContextMixin {
	/** Общая память игры — о блоках на своих местах, а у берега в клетке палубы видно и чужие. */
	@WrapOperation(
		method = "getPathTypeFromState",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/pathfinder/PathTypeCache;getOrCompute(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/pathfinder/PathType;")
	)
	private PathType dragonfly$ashore(PathTypeCache cache, BlockGetter level, BlockPos pos, Operation<PathType> original) {
		return level instanceof Shore shore ? shore.type(pos) : original.call(cache, level, pos);
	}
}
