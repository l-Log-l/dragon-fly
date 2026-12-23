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
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.SectionPos;
import org.jspecify.annotations.Nullable;

/** Сетка, которую пересобирают на ходу: грани в ней разложены по секциям, чтобы встать на место среди остального прозрачного. */
final class Sheet implements AutoCloseable {
	private static final ByteBufferBuilder MEMORY = new ByteBufferBuilder(1 << 16);
	/** Чисел на вершину: место, текстура, нормаль. */
	private static final int NUMBERS = 8;

	/** Готовые грани одной секции и одного слоя. */
	record Part(GpuBuffer buffer, ChunkSectionLayer layer, int x, int y, int z, int first, int count) implements Piece {
		@Override
		public void draw(Sink sink) {
			sink.add(layer, buffer, null, null, first, count);
		}
	}

	/** Они же, пока их собирают. */
	static final class Batch {
		private final ChunkSectionLayer layer;
		private final int x, y, z;
		private float[] numbers = new float[16 * NUMBERS];
		/** Цвет и свет. */
		private int[] looks = new int[16 * 2];
		private int vertices;

		private Batch(ChunkSectionLayer layer, int x, int y, int z) {
			this.layer = layer;
			this.x = x;
			this.y = y;
			this.z = z;
		}

		/** Место — от нуля конструкции. */
		void vertex(double atX, double atY, double atZ, float u, float v, float normalX, float normalY, float normalZ, int color, int light) {
			int i = vertices * NUMBERS, j = vertices * 2;
			if (i == numbers.length) {
				numbers = Arrays.copyOf(numbers, i * 2);
				looks = Arrays.copyOf(looks, j * 2);
			}
			numbers[i] = (float) (atX - x);
			numbers[i + 1] = (float) (atY - y);
			numbers[i + 2] = (float) (atZ - z);
			numbers[i + 3] = u;
			numbers[i + 4] = v;
			numbers[i + 5] = normalX;
			numbers[i + 6] = normalY;
			numbers[i + 7] = normalZ;
			looks[j] = color;
			looks[j + 1] = light;
			vertices++;
		}
	}

	private @Nullable Object key;
	private @Nullable GpuBuffer buffer;
	private List<Part> parts = List.of();
	private final Map<ChunkSectionLayer, Long2ObjectOpenHashMap<Batch>> batches = new EnumMap<>(ChunkSectionLayer.class);

	/** Пора ли собирать заново: из чего она собрана, теперь другое. */
	boolean stale(Object next) {
		if (next.equals(key)) {
			return false;
		}
		key = next;
		return true;
	}

	List<Part> parts() {
		return parts;
	}

	/** Куда складывать грани этой клетки. */
	Batch batch(ChunkSectionLayer layer, int cellX, int cellY, int cellZ) {
		return batches.computeIfAbsent(layer, ignored -> new Long2ObjectOpenHashMap<>()).computeIfAbsent(SectionPos.asLong(cellX >> 4, cellY >> 4, cellZ >> 4),
				ignored -> new Batch(layer, cellX & ~15, cellY & ~15, cellZ & ~15));
	}

	/** Всё сложено: отправляет на видеокарту. */
	void send() {
		List<Batch> all = new ArrayList<>();
		batches.values().forEach(its -> all.addAll(its.values()));
		batches.clear();
		if (all.isEmpty()) {
			parts = List.of();
			return;
		}
		BufferBuilder builder = new BufferBuilder(MEMORY, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
		for (Batch batch : all) {
			for (int vertex = 0; vertex < batch.vertices; vertex++) {
				float[] n = batch.numbers;
				int i = vertex * NUMBERS;
				builder.addVertex(n[i], n[i + 1], n[i + 2], batch.looks[vertex * 2], n[i + 3], n[i + 4], OverlayTexture.NO_OVERLAY, batch.looks[vertex * 2 + 1], n[i + 5], n[i + 6], n[i + 7]);
			}
		}
		try (MeshData mesh = builder.buildOrThrow()) {
			ByteBuffer bytes = mesh.vertexBuffer();
			int size = bytes.remaining();
			if (buffer == null || buffer.size() < size) {
				if (buffer != null) {
					buffer.close();
				}
				buffer = RenderSystem.getDevice().createBuffer(() -> "Dragon Fly water", GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_COPY_DST, size + size / 2);
			}
			RenderSystem.getDevice().createCommandEncoder().writeToBuffer(buffer.slice(0, size), bytes);
		}
		List<Part> ready = new ArrayList<>(all.size());
		int first = 0;
		for (Batch batch : all) {
			int count = batch.vertices / 4 * 6;
			ready.add(new Part(buffer, batch.layer, batch.x, batch.y, batch.z, first, count));
			first += count;
		}
		parts = ready;
	}

	@Override
	public void close() {
		if (buffer != null) {
			buffer.close();
			buffer = null;
		}
		key = null;
		parts = List.of();
	}
}
