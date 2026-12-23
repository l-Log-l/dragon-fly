package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.entity.Course;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.WaterAvoidingRandomFlyingGoal;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;

/** Попугай садится на мачту: она из бревна. */
@Mixin(targets = "net.minecraft.world.entity.animal.parrot.Parrot$ParrotWanderGoal")
abstract class ParrotWanderGoalMixin extends WaterAvoidingRandomFlyingGoal {
	private ParrotWanderGoalMixin(PathfinderMob mob, double speed) {
		super(mob, speed);
	}

	@WrapMethod(method = "getTreePos")
	private @Nullable Vec3 dragonfly$mast(Operation<Vec3> original) {
		return Course.among(mob, () -> original.call());
	}
}
