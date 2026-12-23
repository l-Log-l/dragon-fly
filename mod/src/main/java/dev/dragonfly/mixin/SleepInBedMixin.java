package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.entity.Course;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.SleepInBed;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(SleepInBed.class)
abstract class SleepInBedMixin {
	/** Не упал ли он с кровати: сравнивают его высоту и высоту блока. */
	@WrapMethod(method = "canStillUse")
	private boolean dragonfly$inBed(ServerLevel level, LivingEntity body, long time, Operation<Boolean> original) {
		GlobalPos bed = body.getBrain().getMemory(MemoryModuleType.HOME).orElse(null);
		return bed == null ? original.call(level, body, time) : Course.among(body, bed.pos(), () -> original.call(level, body, time));
	}
}
