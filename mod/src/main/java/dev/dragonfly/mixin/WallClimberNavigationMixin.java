package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.entity.Course;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.navigation.WallClimberNavigation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Паук лезет по борту к тому, кто на палубе. */
@Mixin(WallClimberNavigation.class)
abstract class WallClimberNavigationMixin {
	@WrapOperation(
		method = {"createPath(Lnet/minecraft/world/entity/Entity;I)Lnet/minecraft/world/level/pathfinder/Path;", "moveTo(Lnet/minecraft/world/entity/Entity;D)Z"},
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;blockPosition()Lnet/minecraft/core/BlockPos;")
	)
	private BlockPos dragonfly$onDeck(Entity target, Operation<BlockPos> original) {
		return Course.place(target);
	}
}
