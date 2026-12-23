package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.entity.Course;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import org.spongepowered.asm.mixin.Mixin;

/** Чешуйница прячется в камень корабля. */
@Mixin(targets = "net.minecraft.world.entity.monster.Silverfish$SilverfishMergeWithStoneGoal")
abstract class SilverfishMergeGoalMixin extends RandomStrollGoal {
	private SilverfishMergeGoalMixin(PathfinderMob mob, double speed) {
		super(mob, speed);
	}

	@WrapMethod(method = "canUse")
	private boolean dragonfly$looks(Operation<Boolean> original) {
		return Course.among(mob, () -> original.call());
	}

	@WrapMethod(method = "start")
	private void dragonfly$merges(Operation<Void> original) {
		Course.among(mob, () -> original.call());
	}
}
