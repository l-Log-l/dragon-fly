package dev.dragonfly.create.mixin.world;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.content.kinetics.fan.AirCurrent;
import dev.dragonfly.api.Construct;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Вентилятор корабля дует на тех, кто перед ним. */
@Mixin(value = AirCurrent.class, remap = false)
abstract class AirCurrentMixin {
	@Shadow
	public AABB bounds;

	@WrapMethod(method = "tickAffectedEntities")
	private void dragonfly$among(Level level, Operation<Void> original) {
		Construct.among(level, bounds, () -> original.call(level));
	}
}
