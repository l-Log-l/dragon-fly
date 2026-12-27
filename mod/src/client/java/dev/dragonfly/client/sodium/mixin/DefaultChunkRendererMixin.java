package dev.dragonfly.client.sodium.mixin;

import dev.dragonfly.client.sodium.SodiumLight;
import net.caffeinemc.mods.sodium.client.gl.buffer.GlBuffer;
import net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkShaderInterface;
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = DefaultChunkRenderer.class, remap = false)
abstract class DefaultChunkRendererMixin {
	@Inject(method = "setModelMatrixUniforms", at = @At("TAIL"))
	private static void dragonfly$region(ChunkShaderInterface shader, RenderRegion region, CameraTransform camera, GlBuffer data, CallbackInfo call) {
		SodiumLight.region(region.getOriginX(), region.getOriginY(), region.getOriginZ());
	}
}
