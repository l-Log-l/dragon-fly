package dev.dragonfly.client.isle;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/** Сетка на видеокарте: собрана один раз, а куда её поставить, говорят каждый кадр. */
record Mesh(GpuBuffer corners, int quads) implements AutoCloseable {
	/** Свой порядок полей: сетки в порядке самой игры шейдер-пак дополняет своими, а здесь его нет. */
	static final VertexFormat FORMAT = VertexFormat.builder().add("Position", VertexFormatElement.POSITION).add("Color", VertexFormatElement.COLOR).add("UV0", VertexFormatElement.UV0)
			.add("UV1", VertexFormatElement.UV1).add("Normal", VertexFormatElement.NORMAL).padding(1).build();

	/** @return {@code null}, если рисовать нечего */
	static @Nullable Mesh of(String name, Consumer<BufferBuilder> draw) {
		try (ByteBufferBuilder memory = new ByteBufferBuilder(1 << 14)) {
			BufferBuilder to = new BufferBuilder(memory, VertexFormat.Mode.QUADS, FORMAT);
			draw.accept(to);
			try (MeshData made = to.build()) {
				return made == null ? null : new Mesh(RenderSystem.getDevice().createBuffer(() -> "Dragon Fly isle " + name, GpuBuffer.USAGE_VERTEX, made.vertexBuffer()), made.drawState().vertexCount() / 4);
			}
		}
	}

	@Override
	public void close() {
		corners.close();
	}
}
