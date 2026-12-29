package dev.dragonfly.create.mixin.world;

import com.zurrtum.create.content.contraptions.bearing.ClockworkBearingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = ClockworkBearingBlockEntity.class, remap = false)
public interface ClockworkBearingAccessor {
	@Accessor("assembleNextTick")
	void dragonfly$assemble(boolean next);
}
