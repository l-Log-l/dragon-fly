package dev.dragonfly.create.mixin.world;

import com.zurrtum.create.content.contraptions.ControlledContraptionEntity;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = ControlledContraptionEntity.class, remap = false)
public interface ControlledContraptionAccessor {
	@Accessor("controllerPos")
	BlockPos dragonfly$controller();

	@Accessor("controllerPos")
	void dragonfly$controller(BlockPos pos);
}
