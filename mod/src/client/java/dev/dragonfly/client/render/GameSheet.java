package dev.dragonfly.client.render;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.jspecify.annotations.Nullable;

/** Такая сетка в буфере самой игры: он один на все её секции. */
final class GameSheet extends Sheet {
	private static final ByteBufferBuilder MEMORY = new ByteBufferBuilder(1 << 16);

	/** Готовые грани одной секции и одного слоя. */
	private record Part(GpuBuffer buffer, ChunkSectionLayer layer, int x, int y, int z, int first, int count) implements Piece, GameMesh {
		@Override
		public Mesh shown() {
			return this;
		}

		@Override
		public void draw(Sink sink) {
			sink.add(layer, buffer, null, null, first, count);
		}

		@Override
		public void close() {
			// буфер общий
		}
	}

	private @Nullable GpuBuffer buffer;

	@Override
	protected List<Part> weave(List<Batch> batches) {
		if (batches.isEmpty()) {
			return List.of();
		}
		BufferBuilder builder = new BufferBuilder(MEMORY, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
		for (Batch batch : batches) {
			batch.trace((x, y, z, color, u, v, light, normalX, normalY, normalZ) -> builder.addVertex(x, y, z, color, u, v, OverlayTexture.NO_OVERLAY, light, normalX, normalY, normalZ));
		}
		try (MeshData mesh = builder.buildOrThrow()) {
			ByteBuffer bytes = mesh.vertexBuffer();
			int size = bytes.remaining();
			if (buffer == null || buffer.size() < size) {
				release();
				buffer = RenderSystem.getDevice().createBuffer(() -> "Dragon Fly water", GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_COPY_DST, size + size / 2);
			}
			RenderSystem.getDevice().createCommandEncoder().writeToBuffer(buffer.slice(0, size), bytes);
		}
		List<Part> parts = new ArrayList<>(batches.size());
		int first = 0;
		for (Batch batch : batches) {
			int count = batch.quads() * 6;
			parts.add(new Part(buffer, batch.layer, batch.x, batch.y, batch.z, first, count));
			first += count;
		}
		return parts;
	}

	@Override
	protected void release() {
		if (buffer != null) {
			buffer.close();
			buffer = null;
		}
	}
}
