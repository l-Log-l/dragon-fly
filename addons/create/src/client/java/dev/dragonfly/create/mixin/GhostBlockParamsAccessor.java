package dev.dragonfly.create.mixin;

import com.zurrtum.create.client.catnip.ghostblock.GhostBlockParams;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = GhostBlockParams.class, remap = false)
public interface GhostBlockParamsAccessor {
	@Accessor("pos")
	BlockPos dragonfly$pos();
}
