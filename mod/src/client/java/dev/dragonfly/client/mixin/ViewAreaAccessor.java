package dev.dragonfly.client.mixin;

import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ViewArea.class)
public interface ViewAreaAccessor {
	/** Секция мира, если она не дальше, чем видит игрок. */
	@Invoker("getRenderSection")
	SectionRenderDispatcher.@Nullable RenderSection dragonfly$section(long node);
}
