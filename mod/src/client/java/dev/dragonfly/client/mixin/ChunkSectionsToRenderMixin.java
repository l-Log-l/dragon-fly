package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.dragonfly.client.light.Lit;
import java.util.Collection;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ChunkSectionsToRender.class)
abstract class ChunkSectionsToRenderMixin implements Lit.Holder {
	@Unique
	private @Nullable Lit dragonfly$lit;

	@Override
	public void dragonfly$lit(Lit lit) {
		dragonfly$lit = lit;
	}

	@WrapOperation(method = "renderGroup", at = @At(value = "INVOKE",
			target = "Lcom/mojang/blaze3d/systems/RenderPass;drawMultipleIndexed(Ljava/util/Collection;Lcom/mojang/blaze3d/buffers/GpuBuffer;Lcom/mojang/blaze3d/vertex/VertexFormat$IndexType;Ljava/util/Collection;Ljava/lang/Object;)V"))
	private <T> void dragonfly$draw(RenderPass pass, Collection<RenderPass.Draw<T>> draws, @Nullable GpuBuffer indices, VertexFormat.@Nullable IndexType type, Collection<String> uniforms, T argument, Operation<Void> original, @Local ChunkSectionLayer layer, @Local boolean wireframe) {
		if (dragonfly$lit == null || wireframe) {
			original.call(pass, draws, indices, type, uniforms, argument);
		} else {
			dragonfly$lit.draw(pass, layer, draws, uniforms, (some, names) -> original.call(pass, some, indices, type, names, argument));
		}
	}
}
