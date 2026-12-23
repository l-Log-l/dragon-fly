package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.entity.Course;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.navigation.FlyingPathNavigation;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Тот, к кому идут, стоит на палубе: путь ведёт в её клетку, и пока он не сошёл с места, прокладывать его заново незачем, хоть корабль и летит. */
@Mixin({FlyingPathNavigation.class, GroundPathNavigation.class, PathNavigation.class})
abstract class NavigationTargetMixin {
	@WrapOperation(
		method = "createPath(Lnet/minecraft/world/entity/Entity;I)Lnet/minecraft/world/level/pathfinder/Path;",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;blockPosition()Lnet/minecraft/core/BlockPos;")
	)
	private BlockPos dragonfly$onDeck(Entity target, Operation<BlockPos> original) {
		return Course.place(target);
	}
}
