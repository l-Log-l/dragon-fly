package dev.dragonfly.create.mixin.world;

import com.zurrtum.create.content.kinetics.base.KineticBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = KineticBlockEntity.class, remap = false)
public interface KineticBlockEntityAccessor {
	@Accessor("validationCountdown")
	void dragonfly$validateIn(int ticks);
}
