package dev.dragonfly.client.render;

import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.mixin.ViewAreaAccessor;
import dev.dragonfly.construct.Placement;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Прежняя картинка конструкции, которая только что стала блоками мира. Мир пересобирает свои секции в фоне, и несколько кадров на её
 * месте была бы дыра. Поэтому каждая секция картинки стоит, пока все секции мира, куда переехали её блоки, не покажут их сами.
 */
public final class Ghost implements AutoCloseable {
	/** Секция мира, которую надо дождаться. */
	private static final class Wait {
		private final SectionRenderDispatcher.RenderSection section;
		private final long node;
		/** Что она показывала, когда её в последний раз видели устаревшей; {@code null} — ни разу. */
		private @Nullable SectionMesh old;
		private boolean over;

		private Wait(SectionRenderDispatcher.RenderSection section) {
			this.section = section;
			node = section.getSectionNode();
		}

		/** Звать, когда готовые сетки уже показаны, а новые ещё не заказаны: тогда у чистой секции другая сетка — точно новая. */
		private void look() {
			if (section.getSectionNode() != node) {
				over = true; // игрок ушёл, и она занята другим местом
			} else if (section.isDirty()) {
				old = section.getSectionMesh();
			} else if (section.getSectionMesh() != old) {
				over = true;
			}
		}
	}

	public final ClientConstruct construct;
	private final Placement place;
	private final Map<SectionModel, List<Wait>> waits = new HashMap<>();
	private @Nullable List<Wait> all;
	private @Nullable Frustum frustum;

	/** @param construct уже стоит там, куда переехали её блоки, а чанки двора у неё прежние */
	public Ghost(ClientConstruct construct, Placement place) {
		this.construct = construct;
		this.place = place;
		construct.model.fading = true;
	}

	/** Новый кадр. */
	void look(Vec3 camera, Frustum frustum, ViewArea area) {
		this.frustum = frustum;
		if (all == null) {
			find((ViewAreaAccessor) area);
		}
		construct.model.look(camera, frustum);
	}

	/** Находит секции мира, которые ещё не показывают переехавшие блоки. */
	private void find(ViewAreaAccessor area) {
		Long2ObjectOpenHashMap<Wait> found = new Long2ObjectOpenHashMap<>();
		for (SectionModel section : construct.model.sections()) {
			List<Wait> its = new ArrayList<>();
			for (long node : landed(section)) {
				SectionRenderDispatcher.RenderSection there = area.dragonfly$section(node);
				if (there != null && there.isDirty()) {
					its.add(found.computeIfAbsent(node, ignored -> new Wait(there)));
				}
			}
			waits.put(section, its);
		}
		all = List.copyOf(found.values());
	}

	/** Секции мира, в которые переехали блоки этой секции. */
	private LongOpenHashSet landed(SectionModel section) {
		LongOpenHashSet nodes = new LongOpenHashSet();
		SectionPos at = SectionPos.of(section.node);
		LevelChunk chunk = construct.chunk(at.x(), at.z());
		if (chunk == null) {
			return nodes;
		}
		LevelChunkSection blocks = chunk.getSection(chunk.getSectionIndexFromSectionY(at.y()));
		for (int cell = 0; cell < 4096 && !blocks.hasOnlyAir(); cell++) {
			int x = cell & 15, z = cell >> 4 & 15, y = cell >> 8;
			if (!blocks.getBlockState(x, y, z).isAir()) {
				nodes.add(SectionPos.blockToSection(place.of(BlockPos.asLong(at.minBlockX() + x, at.minBlockY() + y, at.minBlockZ() + z))));
			}
		}
		return nodes;
	}

	/** Убирает из кадра то, что мир уже показывает сам. */
	void settle() {
		all.forEach(Wait::look);
		construct.model.shines &= !over();
		construct.model.seen.removeIf(section -> waits.getOrDefault(section, List.of()).stream().noneMatch(wait -> !wait.over && frustum.isVisible(wait.section.getBoundingBox())));
	}

	/** Весь ли корабль уже показывает мир. */
	public boolean over() {
		return all != null && all.stream().allMatch(wait -> wait.over);
	}

	@Override
	public void close() {
		construct.model.close();
	}
}
