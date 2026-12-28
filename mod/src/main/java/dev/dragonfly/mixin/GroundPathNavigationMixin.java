package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.construct.Shore;
import dev.dragonfly.entity.Course;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(GroundPathNavigation.class)
abstract class GroundPathNavigationMixin {
	/** Отправленный в воздух над кораблём встанет на палубу, а отправленный за борт — на землю под ним. */
	@WrapOperation(
		method = "createPath(Lnet/minecraft/core/BlockPos;I)Lnet/minecraft/world/level/pathfinder/Path;",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/navigation/GroundPathNavigation;findSurfacePosition(Lnet/minecraft/world/level/chunk/LevelChunk;Lnet/minecraft/core/BlockPos;I)Lnet/minecraft/core/BlockPos;")
	)
	private BlockPos dragonfly$surface(GroundPathNavigation self, LevelChunk chunk, BlockPos pos, int reach, Operation<BlockPos> original) {
		BlockPos surface = Shore.surface(chunk.getLevel(), pos);
		return surface == null ? original.call(self, chunk, pos, reach) : surface;
	}

	/** Тот, к кому идут, стоит на палубе: путь ведёт в её клетку, и пока он не сошёл с места, прокладывать его заново незачем, хоть корабль и летит. */
	@WrapOperation(
		method = "createPath(Lnet/minecraft/world/entity/Entity;I)Lnet/minecraft/world/level/pathfinder/Path;",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;blockPosition()Lnet/minecraft/core/BlockPos;")
	)
	private BlockPos dragonfly$target(Entity target, Operation<BlockPos> original) {
		return Course.place(target);
	}
}
