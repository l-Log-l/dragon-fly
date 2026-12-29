package dev.dragonfly.create.mixin.world;

import com.zurrtum.create.content.contraptions.bearing.MechanicalBearingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = MechanicalBearingBlockEntity.class, remap = false)
public interface MechanicalBearingAccessor {
	@Accessor("assembleNextTick")
	void dragonfly$assemble(boolean next);
}
