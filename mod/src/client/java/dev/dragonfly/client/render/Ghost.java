package dev.dragonfly.client.render;

import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.construct.Placement;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Прежняя картинка конструкции, которая только что стала блоками мира. Мир пересобирает свои секции в фоне, и несколько кадров на её
 * месте была бы дыра. Поэтому каждая секция картинки стоит, пока все секции мира, куда переехали её блоки, не покажут их сами. Дорогу туда
 * бережёт {@link Swap}.
 */
public final class Ghost implements AutoCloseable {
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

	/** Начало кадра: мир ещё не заказывал и не показывал того, что в нём сменилось с прошлого. */
	void start(Terrain terrain) {
		if (all == null) {
			find(terrain);
		} else {
			all.forEach(Wait::look);
		}
	}

	/** Что от неё видно. */
	void look(Vec3 camera, Frustum frustum) {
		this.frustum = frustum;
		construct.model.look(camera, frustum);
	}

	/** Находит секции мира, которые ещё не показывают переехавшие блоки. */
	private void find(Terrain terrain) {
		Long2ObjectOpenHashMap<Wait> found = new Long2ObjectOpenHashMap<>();
		for (SectionModel section : construct.model.sections()) {
			List<Wait> its = new ArrayList<>();
			for (long node : landed(section)) {
				Ground there = terrain.at(node);
				if (there != null && there.dragonfly$dirty()) {
					its.add(found.computeIfAbsent(node, ignored -> new Wait(there, true)));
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
		construct.model.seen.removeIf(section -> waits.getOrDefault(section, List.of()).stream().noneMatch(wait -> !wait.over() && frustum.isVisible(box(wait.node))));
	}

	private static AABB box(long node) {
		SectionPos at = SectionPos.of(node);
		return new AABB(at.minBlockX(), at.minBlockY(), at.minBlockZ(), at.minBlockX() + 16, at.minBlockY() + 16, at.minBlockZ() + 16);
	}

	/** Весь ли корабль уже показывает мир. */
	public boolean over() {
		return all != null && all.stream().allMatch(Wait::over);
	}

	@Override
	public void close() {
		construct.model.close();
	}
}
