package dev.dragonfly.client.sodium.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.client.sodium.SodiumLight;
import net.caffeinemc.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderer;
import net.caffeinemc.mods.sodium.client.render.model.AbstractBlockRenderContext;
import net.caffeinemc.mods.sodium.client.render.model.MutableQuadViewImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(value = BlockRenderer.class, remap = false)
abstract class BlockRendererMixin extends AbstractBlockRenderContext {
	/** Куда смотрит грань, Sodium забывает, а от этого зависит, как её затенить у повёрнутой конструкции и откуда на неё падает свет. */
	@ModifyArg(method = "bufferQuad", index = 1, at = @At(value = "INVOKE",
			target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/vertex/builder/ChunkMeshBufferBuilder;push([Lnet/caffeinemc/mods/sodium/client/render/chunk/vertex/format/ChunkVertexEncoder$Vertex;I)V"))
	private int dragonfly$side(int material, @Local(argsOnly = true) MutableQuadViewImpl quad) {
		return material | SodiumLight.mark(ModelQuadFacing.fromDirection(quad.getLightFace()), quad.hasShade(), quad.emissive() || state.emissiveRendering(level, pos));
	}
}
