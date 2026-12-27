package dev.dragonfly.client.render;

import com.google.common.base.Suppliers;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexSorting;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Util;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Собирает сетки секций конструкций. Блоки рисует сама игра, поэтому модели модов выглядят как в мире; очередь и буферы — свои:
 * обход видимых секций мира о дворе ничего не знает.
 */
final class MeshBuilder implements Meshes {
	private static final Logger LOG = LoggerFactory.getLogger("dragonfly/render");
	/** Сколько потоков считает сразу. Буферы каждого — 9 МБ, но память занимает только тронутое. */
	private static final int WORKERS = Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 8);
	/** Сколько секций может ждать своей очереди. Очередь короткая нарочно: иначе корабль, который чинят, собирался бы по старым блокам. */
	private static final int MOST = 128;
	/** Столько времени рабочий собирает подряд, прежде чем отдать готовое, нс: мелкие секции идут десятками за кадр, а крупная — одна. */
	private static final long SPELL = 4_000_000;

	/** Секция, которую пора собрать, и откуда на неё смотрят. */
	private record Job(SectionModel section, RenderSectionRegion region, Vec3 eye) {
	}

	/** @param results {@code null} — не вышло */
	private record Built(Job job, SectionCompiler.@Nullable Results results) {
	}

	private final Minecraft minecraft;
	private final SectionCompiler compiler;
	/** Снимки блоков этого кадра: соседним секциям нужны одни и те же. */
	private Supplier<RenderRegionCache> regions = Suppliers.memoize(RenderRegionCache::new);
	private final ArrayDeque<SectionBufferBuilderPack> free = new ArrayDeque<>();
	private int made;
	/** Свои буферы у того, что собирают прямо в кадре: ждать рабочих ему нельзя. */
	private @Nullable SectionBufferBuilderPack own;
	private final Queue<Job> waiting = new ConcurrentLinkedQueue<>();
	/** Сколько в очереди: сама она, чтобы ответить, пересчитала бы всех. */
	private final AtomicInteger wait = new AtomicInteger();
	private final Queue<Runnable> finished = new ConcurrentLinkedQueue<>();

	MeshBuilder(Minecraft minecraft) {
		this.minecraft = minecraft;
		compiler = new SectionCompiler(minecraft.getBlockRenderer(), minecraft.getBlockEntityRenderDispatcher());
	}

	/** Снимки блоков этого кадра. */
	Supplier<RenderRegionCache> regions() {
		return regions;
	}

	private RenderSectionRegion region(SectionModel section) {
		return regions.get().createRegion(minecraft.level, section.node);
	}

	/** Есть ли свободный рабочий. */
	boolean ready() {
		return !free.isEmpty() || made < WORKERS;
	}

	@Override
	public boolean open(long deadline) {
		int wait = this.wait.get();
		return wait < WORKERS || wait < MOST && System.nanoTime() < deadline;
	}

	private SectionBufferBuilderPack take() {
		if (free.isEmpty()) {
			made++;
			return new SectionBufferBuilderPack();
		}
		return free.pop();
	}

	/** @param clean {@code false} — счёт оборвался, и в буферах осталась недописанная сетка */
	private void give(SectionBufferBuilderPack buffers, boolean clean) {
		if (clean) {
			buffers.clearAll();
			free.push(buffers);
		} else {
			buffers.close();
			made--;
		}
	}

	@Override
	public void finish() {
		regions = Suppliers.memoize(RenderRegionCache::new);
		for (Runnable done = finished.poll(); done != null; done = finished.poll()) {
			done.run();
		}
	}

	/** Считает в фоне, а что с этим сделать, решает уже в кадре. */
	private <T> void later(String name, SectionModel section, SectionBufferBuilderPack buffers, Supplier<T> work, Consumer<T> done) {
		section.busy(true);
		CompletableFuture.supplyAsync(work, Util.backgroundExecutor().forName(name)).whenComplete((result, problem) -> finished.add(() -> {
			section.busy(false);
			if (problem == null) {
				done.accept(result);
			} else {
				LOG.error("Секция конструкции {} не собралась ({})", SectionPos.of(section.node), name, problem);
			}
			give(buffers, problem == null);
		}));
	}

	/** Ставит секцию в очередь; сами рабочие начнут, когда скажут {@link #start}. Ту, что нужна сейчас, собирает на месте. */
	@Override
	public void build(SectionModel section, Vec3 eye, boolean now) {
		if (now) {
			buildNow(section, region(section), eye);
			return;
		}
		section.busy(true);
		wait.incrementAndGet();
		waiting.add(new Job(section, region(section), eye));
	}

	private @Nullable Job next() {
		Job job = waiting.poll();
		if (job != null) {
			wait.decrementAndGet();
		}
		return job;
	}

	/** Зовёт свободных рабочих, если им есть что делать. */
	@Override
	public void start() {
		for (int left = wait.get(); left > 0 && ready(); left--) {
			SectionBufferBuilderPack buffers = take();
			List<Built> built = new ArrayList<>();
			CompletableFuture.supplyAsync(() -> work(buffers, built), Util.backgroundExecutor().forName("dragonfly_section")).whenComplete((clean, problem) -> finished.add(() -> {
				for (Built one : built) {
					one.job.section.busy(false);
					if (one.results != null) {
						show(one.job.section, one.results, one.job.eye);
					}
				}
				give(buffers, problem == null && clean);
			}));
		}
	}

	/** Собирает секции из очереди, пока не выйдет время. Буферы вмещают сколько угодно сеток подряд. */
	private boolean work(SectionBufferBuilderPack buffers, List<Built> built) {
		long end = System.nanoTime() + SPELL;
		for (Job job = next(); job != null; job = System.nanoTime() < end ? next() : null) {
			try {
				built.add(new Built(job, compile(job.section, job.region, job.eye, buffers)));
			} catch (Throwable problem) {
				LOG.error("Секция конструкции {} не собралась", SectionPos.of(job.section.node), problem);
				built.add(new Built(job, null));
				return false;
			}
		}
		return true;
	}

	/**
	 * Собирает {@link Loose рыхлую сетку}.
	 *
	 * @param box   коробка всей конструкции, во дворе
	 * @param wants нужна ли она ещё, когда готова
	 */
	void loosen(SectionModel section, Vec3 eye, AABB box, BooleanSupplier wants) {
		SectionBufferBuilderPack buffers = take();
		RenderSectionRegion region = region(section);
		int version = section.version;
		// не вышло — второй раз не пробует: волна пройдёт и без неё
		section.loosened = version;
		later("dragonfly_loose", section, buffers, () -> new Loose(region, SectionPos.of(section.node), box).compile(() -> compile(section, region, eye, buffers)), results -> {
			if (section.gone() || !wants.getAsBoolean()) {
				results.release();
			} else {
				section.loosen(new BlockMesh(section.node, results, eye));
			}
		});
	}

	private void buildNow(SectionModel section, RenderSectionRegion region, Vec3 eye) {
		if (own == null) {
			own = new SectionBufferBuilderPack();
		}
		try {
			show(section, compile(section, region, eye, own), eye);
			own.clearAll();
		} catch (RuntimeException problem) {
			LOG.error("Секция конструкции {} не собралась", SectionPos.of(section.node), problem);
			own.close();
			own = null;
		}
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
		if (section.gone()) {
			results.release();
		} else {
			section.show(new BlockMesh(section.node, results, eye));
		}
	}

	@Override
	public void sort(SectionModel section, Vec3 eye) {
		if (!ready() || !(section.mesh() instanceof BlockMesh mesh)) {
			return;
		}
		MeshData.SortState state = mesh.sorting(eye);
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

	private static void show(SectionModel section, BlockMesh mesh, ByteBufferBuilder.Result order, Vec3 eye) {
		try (order) {
			if (section.mesh() == mesh) {
				mesh.sorted(order, eye);
			}
		}
	}

	@Override
	public Sheet sheet(BlockPos zero) {
		return new GameSheet();
	}
}
