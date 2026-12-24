package dev.dragonfly.client.render;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexSorting;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.client.renderer.chunk.TranslucencyPointOfView;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Util;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Собирает сетки секций конструкций. Блоки рисует сама игра, поэтому модели модов выглядят как в мире; очередь и буферы — свои:
 * обход видимых секций мира о дворе ничего не знает.
 */
final class MeshBuilder {
	private static final Logger LOG = LoggerFactory.getLogger("dragonfly/render");
	/** Сколько секций считать сразу. Буферы каждой — 9 МБ, но память занимает только тронутое. */
	private static final int WORKERS = Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 8);

	private final SectionCompiler compiler;
	private final ArrayDeque<SectionBufferBuilderPack> free = new ArrayDeque<>();
	private int made;
	private final Queue<Runnable> finished = new ConcurrentLinkedQueue<>();

	MeshBuilder(Minecraft minecraft) {
		compiler = new SectionCompiler(minecraft.getBlockRenderer(), minecraft.getBlockEntityRenderDispatcher());
	}

	/** Есть ли свободный рабочий. */
	boolean ready() {
		return !free.isEmpty() || made < WORKERS;
	}

	private SectionBufferBuilderPack take() {
		if (free.isEmpty()) {
			made++;
			return new SectionBufferBuilderPack();
		}
		return free.pop();
	}

	private void give(SectionBufferBuilderPack buffers, boolean clean) {
		if (clean) {
			buffers.clearAll();
		} else {
			buffers.discardAll();
		}
		free.push(buffers);
	}

	/** Показывает всё, что досчитано. */
	void finish() {
		for (Runnable done = finished.poll(); done != null; done = finished.poll()) {
			done.run();
		}
	}

	/** Считает в фоне, а что с этим сделать, решает уже в кадре. */
	private <T> void later(String name, SectionModel section, SectionBufferBuilderPack buffers, Supplier<T> work, Consumer<T> done) {
		section.busy = true;
		CompletableFuture.supplyAsync(work, Util.backgroundExecutor().forName(name)).whenComplete((result, problem) -> finished.add(() -> {
			section.busy = false;
			if (problem == null) {
				done.accept(result);
			} else {
				LOG.error("Секция конструкции {} не собралась ({})", SectionPos.of(section.node), name, problem);
			}
			give(buffers, problem == null);
		}));
	}

	/** @param eye откуда смотрят, в координатах двора */
	void build(SectionModel section, RenderSectionRegion region, Vec3 eye) {
		SectionBufferBuilderPack buffers = take();
		later("dragonfly_section", section, buffers, () -> compile(section, region, eye, buffers), results -> show(section, results, eye));
	}

	/**
	 * Собирает {@link Loose рыхлую сетку}.
	 *
	 * @param box   коробка всей конструкции, во дворе
	 * @param wants нужна ли она ещё, когда готова
	 */
	void loosen(SectionModel section, RenderSectionRegion region, Vec3 eye, AABB box, BooleanSupplier wants) {
		SectionBufferBuilderPack buffers = take();
		int version = section.version;
		// не вышло — второй раз не пробует: волна пройдёт и без неё
		section.loosened = version;
		later("dragonfly_loose", section, buffers, () -> new Loose(region, SectionPos.of(section.node), box).compile(() -> compile(section, region, eye, buffers)), results -> {
			if (section.gone || !wants.getAsBoolean()) {
				results.release();
			} else {
				section.loosen(upload(section, results, eye));
			}
		});
	}

	/** То же, но сразу: кадр подождёт. */
	void buildNow(SectionModel section, RenderSectionRegion region, Vec3 eye) {
		SectionBufferBuilderPack buffers = take();
		boolean clean = false;
		try {
			show(section, compile(section, region, eye, buffers), eye);
			clean = true;
		} catch (RuntimeException problem) {
			LOG.error("Секция конструкции {} не собралась", SectionPos.of(section.node), problem);
		}
		give(buffers, clean);
	}

	private SectionCompiler.Results compile(SectionModel section, RenderSectionRegion region, Vec3 eye, SectionBufferBuilderPack buffers) {
		SectionPos at = SectionPos.of(section.node);
		SectionCompiler.Results results = compiler.compile(at, region, sorting(section, eye), buffers);
		Flat.mark(results, region, at);
		return results;
	}

	private static VertexSorting sorting(SectionModel section, Vec3 eye) {
		return VertexSorting.byDistance((float) (eye.x - SectionPos.sectionToBlockCoord(SectionPos.x(section.node))),
				(float) (eye.y - SectionPos.sectionToBlockCoord(SectionPos.y(section.node))), (float) (eye.z - SectionPos.sectionToBlockCoord(SectionPos.z(section.node))));
	}

	private static void show(SectionModel section, SectionCompiler.Results results, Vec3 eye) {
		if (section.gone) {
			results.release();
			return;
		}
		section.sortedFrom = BlockPos.containing(eye);
		section.show(upload(section, results, eye));
	}

	private static CompiledSectionMesh upload(SectionModel section, SectionCompiler.Results results, Vec3 eye) {
		CompiledSectionMesh mesh = new CompiledSectionMesh(TranslucencyPointOfView.of(eye, section.node), results);
		results.renderedLayers.forEach((layer, data) -> {
			try (data) {
				mesh.uploadMeshLayer(layer, data, section.node);
			}
		});
		return mesh;
	}

	/** Упорядочивает прозрачные грани заново: на них смотрят уже с другой стороны. */
	void sort(SectionModel section, Vec3 eye) {
		CompiledSectionMesh mesh = section.mesh;
		MeshData.SortState state = mesh.getTransparencyState();
		section.sortedFrom = BlockPos.containing(eye);
		if (state == null) {
			return;
		}
		SectionBufferBuilderPack buffers = take();
		later("dragonfly_sort", section, buffers, () -> state.buildSortedIndexBuffer(buffers.buffer(ChunkSectionLayer.TRANSLUCENT), sorting(section, eye)), order -> {
			if (order != null) {
				show(section, mesh, order, eye);
			}
		});
	}

	private static void show(SectionModel section, CompiledSectionMesh mesh, ByteBufferBuilder.Result order, Vec3 eye) {
		try (order) {
			if (section.mesh == mesh) {
				mesh.uploadLayerIndexBuffer(ChunkSectionLayer.TRANSLUCENT, order, section.node);
				mesh.setTranslucencyPointOfView(TranslucencyPointOfView.of(eye, section.node));
			}
		}
	}
}
