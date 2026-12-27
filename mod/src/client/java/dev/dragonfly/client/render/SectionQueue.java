package dev.dragonfly.client.render;

import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.textures.GpuTextureView;
import dev.dragonfly.client.light.Lit;
import dev.dragonfly.client.light.Shine;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Секции кадра: конструкций и мира вместе. Те, до которых достаёт свет конструкций, рисует наш шейдер, остальные — шейдер игры.
 * Непрозрачные наши собраны в конец слоя, чтобы конвейер менялся один раз; прозрачные идут по расстоянию, и там наши — все от первой до
 * последней.
 */
public final class SectionQueue {
	/** Секции мира, у которых есть продолжение: приписан к {@link ChunkSectionsToRender}. */
	public interface Holder {
		/** Сразу за каждым слоем этих секций рисовать тот же слой тех. */
		void dragonfly$then(ChunkSectionsToRender more);
	}

	private static final ChunkSectionLayer[] LAYERS = ChunkSectionLayer.values();

	/** @param light место её света в {@link Shine}; меньше нуля — её рисует игра */
	private record One(RenderPass.Draw<GpuBufferSlice[]> draw, int light, double distance) {
		private RenderPass.Draw<GpuBufferSlice[]> lit(GpuBufferSlice[] lights) {
			if (light < 0) {
				return draw;
			}
			BiConsumer<GpuBufferSlice[], RenderPass.UniformUploader> before = draw.uniformUploaderConsumer();
			GpuBufferSlice place = lights[light];
			return new RenderPass.Draw<>(draw.slot(), draw.vertexBuffer(), draw.indexBuffer(), draw.indexType(), draw.firstIndex(), draw.indexCount(), (infos, uniforms) -> {
				if (before != null) {
					before.accept(infos, uniforms);
				}
				uniforms.upload(Shine.SECTION, place);
			});
		}
	}

	private final ChunkSectionsToRender world;
	/** {@code null} — видеокарта нашего шейдера не умеет. */
	private final @Nullable Shine shine;
	private final EnumMap<ChunkSectionLayer, List<One>> ours = new EnumMap<>(ChunkSectionLayer.class);
	/** Прозрачные секции конструкций: им ещё искать место среди остальных. */
	private final List<One> own = new ArrayList<>();
	private int indices;

	SectionQueue(ChunkSectionsToRender world, @Nullable Shine shine) {
		this.world = world;
		this.shine = shine;
		indices = world.maxIndicesRequired();
		for (ChunkSectionLayer layer : LAYERS) {
			ours.put(layer, new ArrayList<>());
		}
	}

	/** Ни одной секции мира: их рисует кто-то другой. */
	static ChunkSectionsToRender nothing(GpuTextureView atlas) {
		EnumMap<ChunkSectionLayer, List<RenderPass.Draw<GpuBufferSlice[]>>> draws = new EnumMap<>(ChunkSectionLayer.class);
		for (ChunkSectionLayer layer : LAYERS) {
			draws.put(layer, new ArrayList<>());
		}
		return new ChunkSectionsToRender(atlas, draws, 0, new GpuBufferSlice[0]);
	}

	/** Забирает у игры секции мира рядом с конструкциями, а прозрачные — все: среди них нужно место конструкциям. */
	void world(List<SectionRenderDispatcher.RenderSection> visible, Vec3 camera) {
		int[] next = new int[LAYERS.length], kept = new int[LAYERS.length];
		for (SectionRenderDispatcher.RenderSection section : visible) {
			boolean near = shine != null && shine.reaches(section.getSectionNode());
			int light = -1;
			for (ChunkSectionLayer layer : LAYERS) {
				List<RenderPass.Draw<GpuBufferSlice[]>> draws = world.drawsPerLayer().get(layer);
				int i = layer.ordinal();
				if (section.getSectionMesh().getBuffers(layer) == null || next[i] == draws.size()) {
					continue;
				}
				RenderPass.Draw<GpuBufferSlice[]> draw = draws.get(next[i]++);
				if (near && light < 0) {
					light = shine.world(section.getSectionNode());
				}
				if (layer == ChunkSectionLayer.TRANSLUCENT) {
					ours.get(layer).add(new One(draw, light, section.getBoundingBox().getCenter().distanceToSqr(camera)));
				} else if (near) {
					ours.get(layer).add(new One(draw, light, 0));
				} else {
					draws.set(kept[i]++, draw);
				}
			}
		}
		for (ChunkSectionLayer layer : LAYERS) {
			List<RenderPass.Draw<GpuBufferSlice[]>> draws = world.drawsPerLayer().get(layer);
			draws.subList(kept[layer.ordinal()], next[layer.ordinal()]).clear();
		}
	}

	/**
	 * Добавляет часть конструкции.
	 *
	 * @param distance квадрат расстояния от глаза до её середины; у кого оно одинаково, рисуются в том порядке, в каком добавлены
	 */
	void add(Piece piece, GpuBufferSlice info, int light, double distance) {
		piece.draw((layer, vertices, order, type, first, count) -> {
			if (order == null) {
				indices = Math.max(indices, first + count);
			}
			One one = new One(new RenderPass.Draw<>(0, vertices, order, type, first, count, (ignored, uniforms) -> uniforms.upload("ChunkSection", info)), light, distance);
			if (layer == ChunkSectionLayer.TRANSLUCENT) {
				own.add(one);
			} else {
				ours.get(layer).add(one);
			}
		});
	}

	/** @param lights что вернул {@link Shine#send} */
	ChunkSectionsToRender finish(GpuBufferSlice[] lights) {
		mix(ours.get(ChunkSectionLayer.TRANSLUCENT));
		ChunkSectionsToRender all = new ChunkSectionsToRender(world.textureView(), world.drawsPerLayer(), indices, world.chunkSectionInfos());
		Lit lit = new Lit(shine);
		for (ChunkSectionLayer layer : LAYERS) {
			List<One> its = ours.get(layer);
			List<RenderPass.Draw<GpuBufferSlice[]>> draws = world.drawsPerLayer().get(layer);
			int first = 0, last = its.size() - 1;
			while (first <= last && its.get(first).light < 0) {
				first++;
			}
			while (first <= last && its.get(last).light < 0) {
				last--;
			}
			int before = draws.size();
			for (int i = 0; i < its.size(); i++) {
				One one = its.get(i);
				// между нашими могла оказаться и чужая: рядом с ней конструкций нет, но рисует её тот же шейдер
				draws.add((i > first && i < last && one.light < 0 ? new One(one.draw, Shine.NOTHING, 0) : one).lit(lights));
			}
			if (first <= last) {
				lit.ours(layer, draws.get(before + first), draws.get(before + last));
			}
		}
		if (shine != null) {
			((Lit.Holder) (Object) all).dragonfly$lit(lit);
		}
		return all;
	}

	/** Прозрачные секции мира идут от ближних к дальним (рисуют их с конца); каждая секция конструкции встаёт на своё место среди них. */
	private void mix(List<One> clear) {
		double[] distances = clear.stream().mapToDouble(One::distance).toArray();
		own.sort(Comparator.comparingDouble(One::distance).reversed());
		for (One one : own) {
			int nearer = 0;
			for (double distance : distances) {
				nearer += distance < one.distance ? 1 : 0;
			}
			clear.add(nearer, one);
		}
	}
}
