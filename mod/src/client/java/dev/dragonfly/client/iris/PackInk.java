package dev.dragonfly.client.iris;

import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexEncoder;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.irisshaders.iris.vertices.ExtendedDataHelper;
import net.irisshaders.iris.vertices.sodium.terrain.ChunkVertexExtension;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;

/** Что шейдер-паку нужно знать о грани, которую собрали мы, а не Sodium: по этому он и отличает воду от стекла. */
public final class PackInk {
	private final int block;
	private final byte lamp;

	/** @param state чья это грань */
	public PackInk(BlockState state) {
		var numbers = WorldRenderingSettings.INSTANCE.getBlockStateIds();
		block = numbers == null ? -1 : numbers.getOrDefault(state, -1);
		lamp = (byte) state.getLightEmission();
	}

	/** Грань вся в одной клетке. */
	public void mark(ChunkVertexEncoder.Vertex[] quad) {
		float x = 0, y = 0, z = 0;
		for (ChunkVertexEncoder.Vertex corner : quad) {
			x += corner.x / quad.length;
			y += corner.y / quad.length;
			z += corner.z / quad.length;
		}
		for (ChunkVertexEncoder.Vertex corner : quad) {
			((ChunkVertexExtension) corner).iris$setData(lamp, (byte) ExtendedDataHelper.FLUID_RENDER_TYPE, block, Mth.floor(x), Mth.floor(y), Mth.floor(z));
		}
	}
}
