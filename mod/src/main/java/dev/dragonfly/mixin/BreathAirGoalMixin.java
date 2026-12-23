package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.entity.Course;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.BreathAirGoal;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Дельфин в залитом трюме ищет воздух: клетки перебираются от него самого. */
@Mixin(BreathAirGoal.class)
abstract class BreathAirGoalMixin {
	@Shadow
	@Final
	private PathfinderMob mob;

	@WrapMethod(method = "findAirPosition")
	private void dragonfly$onDeck(Operation<Void> original) {
		Course.among(mob, () -> original.call());
	}
}
