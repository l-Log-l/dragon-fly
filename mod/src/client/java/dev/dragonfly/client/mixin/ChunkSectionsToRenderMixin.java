package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.dragonfly.client.light.Lit;
import dev.dragonfly.client.render.SectionQueue;
import java.util.Collection;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ChunkSectionsToRender.class)
abstract class ChunkSectionsToRenderMixin implements Lit.Holder, SectionQueue.Holder {
	@Unique
	private @Nullable Lit dragonfly$lit;
	@Unique
	private @Nullable ChunkSectionsToRender dragonfly$more;

	@Override
	public void dragonfly$lit(Lit lit) {
		dragonfly$lit = lit;
	}

	@Override
	public void dragonfly$then(ChunkSectionsToRender more) {
		dragonfly$more = more;
	}

	/** Оборачивает всё целиком: Sodium рисует слой сам, а до тела метода уже не доходит. */
	@WrapMethod(method = "renderGroup")
	private void dragonfly$andMore(ChunkSectionLayerGroup group, GpuSampler sampler, Operation<Void> original) {
		original.call(group, sampler);
		if (dragonfly$more != null) {
			dragonfly$more.renderGroup(group, sampler);
		}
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
