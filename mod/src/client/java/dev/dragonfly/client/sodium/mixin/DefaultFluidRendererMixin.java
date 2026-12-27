package dev.dragonfly.client.sodium.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.client.sodium.SodiumLight;
import net.caffeinemc.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.DefaultFluidRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.material.Material;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.builder.ChunkMeshBufferBuilder;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexEncoder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = DefaultFluidRenderer.class, remap = false)
abstract class DefaultFluidRendererMixin {
	/** То же, что и у блоков. Изнанка грани светится и затенена так же, как лицо, а низ Sodium не затеняет вовсе. */
	@WrapOperation(method = "writeQuad", at = @At(value = "INVOKE",
			target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/vertex/builder/ChunkMeshBufferBuilder;push([Lnet/caffeinemc/mods/sodium/client/render/chunk/vertex/format/ChunkVertexEncoder$Vertex;Lnet/caffeinemc/mods/sodium/client/render/chunk/terrain/material/Material;)V"))
	private void dragonfly$side(ChunkMeshBufferBuilder buffer, ChunkVertexEncoder.Vertex[] quad, Material material, Operation<Void> original, @Local(argsOnly = true) ModelQuadFacing facing,
			@Local(argsOnly = true) boolean back) {
		// без стороны только наклонная поверхность
		ModelQuadFacing side = !facing.isAligned() ? ModelQuadFacing.POS_Y : back ? facing.getOpposite() : facing;
		buffer.push(quad, material.bits() | SodiumLight.mark(side, side != ModelQuadFacing.NEG_Y, false));
	}
}
