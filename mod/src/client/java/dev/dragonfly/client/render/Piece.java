package dev.dragonfly.client.render;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import org.jspecify.annotations.Nullable;

/** Часть картинки конструкции: секция её блоков или вода в этой секции. */
interface Piece {
	/** Кому отдают, что рисовать. */
	interface Sink {
		/** @param indices порядок вершин; {@code null} — по четыре подряд */
		void add(ChunkSectionLayer layer, GpuBuffer vertices, @Nullable GpuBuffer indices, VertexFormat.@Nullable IndexType type, int first, int count);
	}

	// угол куба 16×16×16, в котором она вся, — от нуля конструкции; от него отсчитаны и вершины

	int x();

	int y();

	int z();

	void draw(Sink sink);
}
