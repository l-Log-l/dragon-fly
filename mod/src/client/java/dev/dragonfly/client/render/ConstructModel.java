package dev.dragonfly.client.render;

import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.light.Shine;
import dev.dragonfly.construct.Frame;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.TranslucencyPointOfView;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Как выглядит одна конструкция: сетки её секций и поза на этот кадр. */
public final class ConstructModel implements AutoCloseable {
	/** Ближе этого новая секция собирается в том же кадре: иначе на миг не было бы ни блоков мира, ни конструкции. */
	private static final double NEAR = 48 * 48;
	/** Прозрачное вплотную к глазам упорядочивают при каждом шаге, квадрат расстояния до середины секции. */
	private static final double CLOSE = 24 * 24;

	final ClientConstruct construct;
	private final Long2ObjectOpenHashMap<SectionModel> sections = new Long2ObjectOpenHashMap<>();
	/** Секции, которые надо собрать. */
	private final List<SectionModel> dirty = new ArrayList<>();

	// на этот кадр
	Frame frame = Frame.ZERO;
	/** Глаз от нуля конструкции, в её осях, и он же во дворе. */
	Vec3 eye = Vec3.ZERO, yardEye = Vec3.ZERO;
	/** Квадрат расстояния от глаза до её коробки. */
	double distance;
	/** Попадает ли в кадр её свет: он достаёт дальше блоков. */
	boolean shines;
	/** Секции с сетками, которые попали в кадр. */
	final List<SectionModel> seen = new ArrayList<>();
	final List<BlockEntityRenderState> blockEntities = new ArrayList<>();

	public ConstructModel(ClientConstruct construct) {
		this.construct = construct;
	}

	Iterable<SectionModel> sections() {
		return sections.values();
	}

	/** В секции двора или рядом с ней что-то сменилось. */
	void dirty(int x, int y, int z, boolean byPlayer) {
		long node = SectionPos.asLong(x, y, z);
		SectionModel section = sections.get(node);
		if (section == null) {
			if (!hasBlocks(x, y, z)) {
				return;
			}
			section = new SectionModel(node, construct.zero);
			sections.put(node, section);
		}
		section.urgent |= byPlayer;
		if (!section.dirty) {
			section.dirty = true;
			dirty.add(section);
		}
	}

	private boolean hasBlocks(int x, int y, int z) {
		LevelChunk chunk = construct.chunk(x, z);
		int index = construct.level().getSectionIndexFromSectionY(y);
		return chunk != null && index >= 0 && index < chunk.getSectionsCount() && !chunk.getSection(index).hasOnlyAir();
	}

	/** Новый кадр: где она сейчас и что от неё видно. */
	void look(Vec3 camera, Frustum frustum) {
		frame = construct.frame();
		eye = frame.in(camera.x, camera.y, camera.z);
		yardEye = eye.add(construct.zero.getX(), construct.zero.getY(), construct.zero.getZ());
		distance = construct.box().distanceToSqr(eye);
		seen.clear();
		shines = frustum.isVisible(frame.out(construct.box().inflate(Shine.REACH)));
		if (shines && frustum.isVisible(frame.out(construct.box()))) {
			for (SectionModel section : sections.values()) {
				if (section.mesh != null && frustum.isVisible(frame.out(new AABB(section.x, section.y, section.z, section.x + 16, section.y + 16, section.z + 16)))) {
					seen.add(section);
				}
			}
		}
	}

	boolean stale() {
		return !dirty.isEmpty();
	}

	/** @param playerNow собирать ли сразу то, что сменил сам игрок, @param nearNow и всё, что рядом с ним */
	void build(MeshBuilder builder, RenderRegionCache cache, boolean playerNow, boolean nearNow, long deadline) {
		for (int i = 0; i < dirty.size(); i++) {
			SectionModel section = dirty.get(i);
			int x = SectionPos.x(section.node), y = SectionPos.y(section.node), z = SectionPos.z(section.node);
			if (section.gone) {
				section.dirty = false;
			} else if (!hasBlocks(x, y, z)) {
				section.dirty = false;
				section.close();
				sections.remove(section.node);
				seen.remove(section);
			} else if (!section.busy && lit(x, z, section.mesh == null ? 0 : 1)) {
				boolean now = distance < NEAR && (section.mesh == null || nearNow || playerNow && section.urgent) && System.nanoTime() < deadline;
				if (!builder.ready()) {
					break;
				}
				section.dirty = section.urgent = false;
				var region = cache.createRegion(construct.level(), section.node);
				if (now) {
					builder.buildNow(section, region, yardEye);
				} else {
					builder.build(section, region, yardEye);
				}
			}
		}
		dirty.removeIf(section -> !section.dirty);
	}

	/** Пришёл ли вместе с чанком и его соседями их свет. Соседей может и не быть: они есть только там, куда дошли блоки. */
	private boolean lit(int x, int z, int reach) {
		LevelLightEngine light = construct.level().getLightEngine();
		for (int dx = -reach; dx <= reach; dx++) {
			for (int dz = -reach; dz <= reach; dz++) {
				if (construct.chunk(x + dx, z + dz) != null && !light.lightOnInColumn(SectionPos.getZeroNode(x + dx, z + dz))) {
					return false;
				}
			}
		}
		return true;
	}

	/** Прозрачные грани рисуют от дальних к ближним; когда конструкция поворачивается, порядок меняется. */
	void sort(MeshBuilder builder) {
		BlockPos from = BlockPos.containing(yardEye);
		for (SectionModel section : seen) {
			if (section.busy || !section.mesh.hasTranslucentGeometry() || from.equals(section.sortedFrom)) {
				continue;
			}
			TranslucencyPointOfView view = TranslucencyPointOfView.of(yardEye, section.node);
			boolean close = eye.distanceToSqr(section.x + 8, section.y + 8, section.z + 8) < CLOSE;
			if ((close || view.isAxisAligned() || section.mesh.isDifferentPointOfView(view)) && builder.ready()) {
				builder.sort(section, yardEye);
			}
		}
	}

	/** Все сетки устарели: сменились настройки или ресурсы. */
	void reset() {
		List<SectionModel> old = List.copyOf(sections.values());
		close();
		for (SectionModel section : old) {
			dirty(SectionPos.x(section.node), SectionPos.y(section.node), SectionPos.z(section.node), false);
		}
	}

	@Override
	public void close() {
		Shine.forget(construct.light);
		sections.values().forEach(SectionModel::close);
		sections.clear();
		dirty.clear();
		seen.clear();
		blockEntities.clear();
	}
}
