package dev.dragonfly.lithium.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.construct.Shore;
import net.minecraft.world.level.pathfinder.FlyNodeEvaluator;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathfindingContext;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(FlyNodeEvaluator.class)
abstract class FlyNodeEvaluatorMixin {
	/** Тому, кто летает, то же, что и тому, кто ходит. */
	@WrapOperation(method = "getPathType", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/pathfinder/FlyNodeEvaluator;checkNeighbourBlocks(Lnet/minecraft/world/level/pathfinder/PathfindingContext;IIILnet/minecraft/world/level/pathfinder/PathType;)Lnet/minecraft/world/level/pathfinder/PathType;"))
	private PathType dragonfly$ashore(PathfindingContext context, int x, int y, int z, PathType type, Operation<PathType> original) {
		return context.level() instanceof Shore ? WalkNodeEvaluator.checkNeighbourBlocks(context, x, y, z, type) : original.call(context, x, y, z, type);
	}
}
