package dev.dragonfly.client.sodium.mixin;

import com.mojang.blaze3d.textures.GpuSampler;
import dev.dragonfly.client.sodium.Painter;
import dev.dragonfly.client.sodium.SodiumLight;
import dev.dragonfly.client.sodium.SodiumTerrain;
import net.caffeinemc.mods.sodium.client.gl.buffer.GlBuffer;
import net.caffeinemc.mods.sodium.client.gl.device.CommandList;
import net.caffeinemc.mods.sodium.client.gl.device.MultiDrawBatch;
import net.caffeinemc.mods.sodium.client.gl.device.RenderDevice;
import net.caffeinemc.mods.sodium.client.gl.tessellation.GlTessellation;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkRenderMatrices;
import net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.ShaderChunkRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.SharedQuadIndexBuffer;
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataUnsafe;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.ChunkRenderListIterable;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkShaderInterface;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexType;
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform;
import net.caffeinemc.mods.sodium.client.util.FogParameters;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = DefaultChunkRenderer.class, remap = false)
abstract class DefaultChunkRendererMixin extends ShaderChunkRenderer implements Painter {
	@Shadow
	@Final
	private SharedQuadIndexBuffer sharedIndexBuffer;

	private DefaultChunkRendererMixin(RenderDevice device, ChunkVertexType type) {
		super(device, type);
	}

	@Shadow
	private static void addLocalIndexedDrawCommands(MultiDrawBatch batch, long mesh, int faces) {
		throw new AssertionError();
	}

	@Shadow
	private static void addSharedIndexedDrawCommands(MultiDrawBatch batch, long mesh, int faces) {
		throw new AssertionError();
	}

	@Shadow
	private static void executeDrawBatch(CommandList commands, GlTessellation vertices, MultiDrawBatch batch) {
		throw new AssertionError();
	}

	@Shadow
	private GlTessellation prepareTessellation(CommandList commands, RenderRegion.DeviceResources resources) {
		throw new AssertionError();
	}

	@Shadow
	private GlTessellation prepareIndexedTessellation(CommandList commands, RenderRegion.DeviceResources resources) {
		throw new AssertionError();
	}

	@Inject(method = "setModelMatrixUniforms", at = @At("TAIL"))
	private static void dragonfly$region(ChunkShaderInterface shader, RenderRegion region, CameraTransform camera, GlBuffer data, CallbackInfo call) {
		SodiumLight.region(region.getOriginX(), region.getOriginY(), region.getOriginZ());
	}

	/** Мир этим слоем уже нарисован, а программа ещё включена. */
	@Inject(method = "render", at = @At(value = "INVOKE",
			target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/ShaderChunkRenderer;end(Lnet/caffeinemc/mods/sodium/client/render/chunk/terrain/TerrainRenderPass;)V"))
	private void dragonfly$fleet(ChunkRenderMatrices matrices, CommandList commands, ChunkRenderListIterable lists, TerrainRenderPass pass, CameraTransform camera, FogParameters fog, boolean indexed,
			GpuSampler sampler, CallbackInfo call) {
		SodiumTerrain.draw(this, matrices, commands, pass, indexed && pass.isTranslucent());
	}

	@Override
	public void dragonfly$add(MultiDrawBatch batch, long mesh, int faces, boolean sorted) {
		// не у всякой секции порядок свой: где он ни на что не влияет, он один на всех
		if (sorted && SectionRenderDataUnsafe.isLocalIndex(mesh)) {
			addLocalIndexedDrawCommands(batch, mesh, faces);
		} else {
			addSharedIndexedDrawCommands(batch, mesh, faces);
		}
	}

	@Override
	public void dragonfly$draw(CommandList commands, RenderRegion.DeviceResources resources, MultiDrawBatch batch, boolean sorted) {
		if (!sorted) {
			sharedIndexBuffer.ensureCapacity(commands, batch.getIndexBufferSize());
		}
		executeDrawBatch(commands, sorted ? prepareIndexedTessellation(commands, resources) : prepareTessellation(commands, resources), batch);
	}

	@Override
	public ChunkShaderInterface dragonfly$shader() {
		return activeProgram.getInterface();
	}

	@Override
	public ChunkVertexType dragonfly$vertices() {
		return vertexType;
	}
}
