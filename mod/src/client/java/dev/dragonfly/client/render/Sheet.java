package dev.dragonfly.client.render;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.material.Fluid;
import org.jspecify.annotations.Nullable;

/** Сетка, которую пересобирают на ходу: грани в ней разложены по секциям, чтобы встать на место среди остального прозрачного. */
public abstract class Sheet implements AutoCloseable {
	/** Чисел на вершину: место, текстура, нормаль. */
	private static final int NUMBERS = 8;

	/** Кому рассказывают о вершинах, по четыре на грань. Место — от угла секции, цвет — ARGB. */
	public interface Ink {
		void vertex(float x, float y, float z, int color, float u, float v, int light, float normalX, float normalY, float normalZ);
	}

	/** Грани одной жидкости в одной секции. */
	public static final class Batch {
		public final Fluid fluid;
		public final ChunkSectionLayer layer;
		/** Угол секции от нуля конструкции. */
		public final int x, y, z;
		/** Чьи картинки на них: оживлённые нужны каждый кадр. */
		public final Set<TextureAtlasSprite> sprites = new ReferenceOpenHashSet<>();
		private float[] numbers = new float[16 * NUMBERS];
		/** Цвет и свет. */
		private int[] looks = new int[16 * 2];
		private int vertices;

		private Batch(Fluid fluid, int x, int y, int z) {
			this.fluid = fluid;
			layer = ItemBlockRenderTypes.getRenderLayer(fluid.defaultFluidState());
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

		public int quads() {
			return vertices / 4;
		}

		/** Рассказывает обо всех вершинах по порядку. */
		public void trace(Ink ink) {
			float[] n = numbers;
			for (int vertex = 0; vertex < vertices; vertex++) {
				int i = vertex * NUMBERS;
				ink.vertex(n[i], n[i + 1], n[i + 2], looks[vertex * 2], n[i + 3], n[i + 4], looks[vertex * 2 + 1], n[i + 5], n[i + 6], n[i + 7]);
			}
		}
	}

	private @Nullable Object key;
	private List<? extends Piece> parts = List.of();
	private final Map<Fluid, Long2ObjectOpenHashMap<Batch>> batches = new HashMap<>();

	/** Пора ли собирать заново: из чего она собрана, теперь другое. */
	boolean stale(Object next) {
		if (next.equals(key)) {
			return false;
		}
		key = next;
		return true;
	}

	List<? extends Piece> parts() {
		return parts;
	}

	/** Куда складывать грани жидкости в этой клетке. */
	Batch batch(Fluid fluid, int cellX, int cellY, int cellZ) {
		return batches.computeIfAbsent(fluid, ignored -> new Long2ObjectOpenHashMap<>()).computeIfAbsent(SectionPos.asLong(cellX >> 4, cellY >> 4, cellZ >> 4),
				ignored -> new Batch(fluid, cellX & ~15, cellY & ~15, cellZ & ~15));
	}

	/** Всё сложено. */
	void send() {
		List<Batch> all = new ArrayList<>();
		batches.values().forEach(its -> all.addAll(its.values()));
		batches.clear();
		parts = weave(all);
	}

	/** Собирает из граней сетки вместо прежних. */
	protected abstract List<? extends Piece> weave(List<Batch> batches);

	/** Освобождает всё, что занято сетками. */
	protected abstract void release();

	/** Убирает всё; собрать заново можно и после этого. */
	@Override
	public final void close() {
		key = null;
		parts = List.of();
		release();
	}
}
