package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.entity.Course;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.target.TargetGoal;
import net.minecraft.world.level.pathfinder.Path;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Довёл ли путь до цели. */
@Mixin(TargetGoal.class)
abstract class TargetGoalMixin {
	@WrapOperation(method = "canReach", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;getBlockX()I"))
	private int dragonfly$x(LivingEntity target, Operation<Integer> original, @Local Path path) {
		return Course.beside(path, target).getX();
	}

	@WrapOperation(method = "canReach", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;getBlockZ()I"))
	private int dragonfly$z(LivingEntity target, Operation<Integer> original, @Local Path path) {
		return Course.beside(path, target).getZ();
	}
}
