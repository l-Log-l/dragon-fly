package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.entity.Course;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.TryFindWaterGoal;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Дельфин на палубе ищет воду вокруг себя. */
@Mixin(TryFindWaterGoal.class)
abstract class TryFindWaterGoalMixin {
	@Shadow
	@Final
	private PathfinderMob mob;

	@WrapMethod(method = "start")
	private void dragonfly$onDeck(Operation<Void> original) {
		Course.among(mob, () -> original.call());
	}
}
