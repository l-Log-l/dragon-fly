package dev.dragonfly.client.sodium;

import dev.dragonfly.client.iris.ShaderPack;
import dev.dragonfly.client.render.Meshes;
import dev.dragonfly.client.render.SectionModel;
import dev.dragonfly.client.render.Sheet;
import dev.dragonfly.client.render.Shown;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import net.caffeinemc.mods.sodium.client.gl.device.CommandList;
import net.caffeinemc.mods.sodium.client.gl.device.RenderDevice;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkRenderMatrices;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.BuilderTaskOutput;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.ChunkBuildOutput;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.ChunkSortOutput;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.executor.ChunkBuilder;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.executor.ChunkJobCollector;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.executor.ChunkJobResult;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.tasks.ChunkBuilderMeshingTask;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.tasks.ChunkBuilderSortingTask;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.tasks.ChunkBuilderTask;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.SortBehavior;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.data.DynamicData;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.data.DynamicTopoData;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexType;
import net.caffeinemc.mods.sodium.client.world.LevelSlice;
import net.caffeinemc.mods.sodium.client.world.cloned.ChunkRenderContext;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Секции всех конструкций у Sodium. Собирают их его рабочие из тех же блоков и по тем же правилам, что и мир, лежат они в его буферах и
 * рисуются его шейдером: сам он о них не знает, и ни искать их, ни упорядочивать за нас не станет. Живёт, пока он не начнёт всё заново.
 */
public final class Fleet implements Meshes, AutoCloseable {
	private static final Logger LOG = LoggerFactory.getLogger("dragonfly/render");
	/** Сколько секций может ждать своей очереди: как у сборщика на буферах самой игры. */
	private static final int MOST = 128;

	/** Что досчитал рабочий, для кого и откуда на неё тогда смотрели. */
	private record Done(SectionModel section, Berth berth, Vec3 eye, ChunkJobResult<? extends ChunkSortOutput> result) {
	}

	private final ClientLevel level;
	private final ChunkBuilder builder;
	private final RenderRegionManager regions;
	private final Painter painter;
	final SortBehavior sorting;

	private final List<Pack> packs = new ArrayList<>();
	/** Что видно глазу и что — солнцу: по второму шейдер-пак рисует тени. Называют сейчас того, кто в {@code muster}. */
	private final Muster sight = new Muster(false), shade = new Muster(true);
	private Muster muster = sight;
	private final Queue<Done> ready = new ConcurrentLinkedQueue<>();
	/** Сколько заказано и ещё не пришло. */
	private int waiting;

	// этот кадр
	private int frame;
	private @Nullable Copies copies;
	/** Чего этот кадр дождётся и сколько его. */
	private ChunkJobCollector urgent = new ChunkJobCollector(result -> { });
	private int hurried;
	/** Вода трюмов: её собирают, когда уже ясно, что попало в кадр. */
	private final List<BuilderTaskOutput> poured = new ArrayList<>();

	public Fleet(ClientLevel level, ChunkBuilder builder, RenderRegionManager regions, SortBehavior sorting, Painter painter) {
		this.level = level;
		this.builder = builder;
		this.regions = regions;
		this.sorting = sorting;
		this.painter = painter;
	}

	/** Вызывает работу с буферами Sodium так, как он сам: вне её он о чужих привязках ничего не помнит. */
	private static void managed(Consumer<CommandList> work) {
		RenderDevice.enterManagedCode();
		try (CommandList commands = RenderDevice.INSTANCE.createCommandList()) {
			work.accept(commands);
		} finally {
			RenderDevice.exitManagedCode();
		}
	}

	/** Находит секции место. */
	Berth moor(SectionPos at) {
		for (Pack pack : packs) {
			Berth berth = pack.moor(at);
			if (berth != null) {
				return berth;
			}
		}
		Pack pack = new Pack(regions.getStagingBuffer());
		packs.add(pack);
		return pack.moor(at);
	}

	// сборка

	@Override
	public void finish() {
		frame++;
		copies = null;
		urgent = new ChunkJobCollector(result -> { });
		hurried = 0;
		collect();
		if (packs.stream().anyMatch(Pack::idle)) {
			managed(commands -> packs.removeIf(pack -> pack.tidy(commands)));
		}
	}

	@Override
	public boolean open(long deadline) {
		return waiting < builder.getTotalThreadCount() || waiting < MOST && System.nanoTime() < deadline;
	}

	@Override
	public void build(SectionModel section, Vec3 eye, boolean now) {
		SectionPos at = SectionPos.of(section.node);
		if (copies == null) {
			copies = new Copies(level);
		}
		ChunkRenderContext blocks = LevelSlice.prepare(level, at, copies);
		if (blocks == null) {
			section.show(moor(at));
			return;
		}
		Berth berth = section.mesh() instanceof Berth its ? its : moor(at);
		// кадр ждёт столько, сколько рабочие успеют в два захода; остальное покажет следующий
		boolean soon = now && hurried < 2 * (builder.getTotalThreadCount() + 1);
		order(section, berth, eye, new ChunkBuilderMeshingTask(berth, frame, new Vector3d(eye.x, eye.y, eye.z), blocks, sorting, false), soon);
	}

	@Override
	public void sort(SectionModel section, Vec3 eye) {
		if (waiting >= MOST || !(section.mesh() instanceof Berth berth)) {
			return;
		}
		berth.prepareTrigger(false);
		ChunkBuilderSortingTask task = ChunkBuilderSortingTask.createTask(berth, frame, new Vector3d(eye.x, eye.y, eye.z));
		if (task == null) {
			berth.sorted(eye);
		} else {
			order(section, berth, eye, task, false);
		}
	}

	/** @param soon показать уже в этом кадре: он подождёт */
	private <T extends ChunkSortOutput> void order(SectionModel section, Berth berth, Vec3 eye, ChunkBuilderTask<T> task, boolean soon) {
		section.busy(true);
		waiting++;
		ChunkJobCollector collector = urgent;
		var job = builder.scheduleTask(task, soon, result -> {
			// сначала положить, потом сказать: главный поток заберёт сразу
			ready.add(new Done(section, berth, eye, result));
			if (soon) {
				collector.onJobFinished(result);
			}
		}, soon);
		if (soon) {
			hurried++;
			urgent.addSubmittedJob(job);
		}
	}

	/** Рабочие Sodium начинают сами, как только им что-то дали; здесь ждут только спешное. */
	@Override
	public void start() {
		if (hurried > 0) {
			urgent.awaitCompletion(builder);
			collect();
		}
	}

	/** Показывает всё, что досчитано. */
	private void collect() {
		List<Done> good = new ArrayList<>();
		List<BuilderTaskOutput> outputs = new ArrayList<>();
		for (Done done = ready.poll(); done != null; done = ready.poll()) {
			waiting--;
			done.section.busy(false);
			ChunkSortOutput output = null;
			try {
				output = done.result.unwrap();
			} catch (RuntimeException problem) {
				LOG.error("Секция конструкции {} не собралась", SectionPos.of(done.section.node), problem);
			}
			if (output != null && !done.section.gone() && !done.berth.isDisposed()) {
				good.add(done);
				outputs.add(output);
				continue;
			}
			if (output != null) {
				output.destroy();
			}
			if (done.section.mesh() != done.berth) {
				done.berth.close(); // своей сетки у неё ещё не было, и место занято зря
			}
		}
		upload(outputs, () -> {
			for (Done done : good) {
				show(done, done.result.unwrap());
			}
		});
	}

	/** Отдаёт сетки видеокарте. После {@code shown} их копии здесь уже не нужны. */
	private void upload(List<BuilderTaskOutput> outputs, Runnable shown) {
		if (outputs.isEmpty()) {
			return;
		}
		try {
			managed(commands -> {
				regions.uploadResults(commands, outputs);
				packs.forEach(Pack::settle);
			});
			shown.run();
		} finally {
			outputs.forEach(BuilderTaskOutput::destroy);
		}
	}

	private static void show(Done done, ChunkSortOutput output) {
		Berth berth = done.berth;
		if (output instanceof ChunkBuildOutput mesh) {
			berth.setInfo(mesh.info);
			if (mesh.translucentData != null) {
				if (mesh.translucentData instanceof DynamicData data) {
					data.discardGeometryPlanes(); // по ним Sodium следит за своими секциями, а за нашими — Berth
				}
				berth.setTranslucentData(mesh.translucentData);
			}
			done.section.show(berth);
			// прозрачное не изменилось — и порядок остался прежний, от прежнего глаза
			if (!mesh.isReusingUploadedIndexData()) {
				berth.sorted(done.eye);
			}
			return;
		}
		DynamicTopoData.DynamicTopoSorter sorter = output.getDynamicSorter();
		if (sorter != null && berth.getTranslucentData() instanceof DynamicTopoData data && data.isMatchingSorter(sorter)) {
			// что он узнал об этих гранях: получается ли упорядочить их раз и надолго
			data.checkAndApplyGFNITriggerOff(sorter);
			data.checkAndApplyDirectTriggerOn(sorter);
			data.checkAndApplyDirectTriggerOff(sorter);
			data.applyTopoSortFailureCounterChange(sorter);
		}
		berth.sorted(done.eye);
	}

	// вода

	@Override
	public Sheet sheet(BlockPos zero) {
		return new FleetSheet(this, zero);
	}

	ChunkVertexType vertices() {
		return painter.dragonfly$vertices();
	}

	int frame() {
		return frame;
	}

	/** Эту сетку собрали уже после рабочих: она уйдёт на видеокарту вместе со смотром. */
	void pour(Berth berth, ChunkBuildOutput mesh) {
		berth.setInfo(mesh.info);
		poured.add(mesh);
	}

	// кадр

	@Override
	public void muster(boolean sun) {
		muster = sun ? shade : sight;
		muster.clear();
	}

	@Override
	public boolean show(Shown part) {
		return muster.show(part);
	}

	@Override
	public void send() {
		poured.removeIf(mesh -> {
			if (mesh.render.isDisposed()) {
				mesh.destroy();
				return true;
			}
			return false;
		});
		upload(poured, () -> { });
		poured.clear();
		muster.send();
	}

	/** Sodium нарисовал этим слоем мир — теперь им же то, что собрал смотр. */
	void draw(Painter painter, ChunkRenderMatrices matrices, CommandList commands, TerrainRenderPass pass, boolean sorted) {
		if (painter == this.painter) {
			(ShaderPack.shadows() ? shade : sight).draw(painter, matrices, commands, pass, sorted);
		}
	}

	/** Sodium начинает всё заново: рабочие уже остановлены, а его буферы ещё целы. */
	@Override
	public void close() {
		for (Done done = ready.poll(); done != null; done = ready.poll()) {
			try {
				done.result.unwrap().destroy();
			} catch (RuntimeException problem) {
				LOG.error("Секция конструкции {} не собралась", SectionPos.of(done.section.node), problem);
			}
		}
		poured.forEach(BuilderTaskOutput::destroy);
		poured.clear();
		try (CommandList commands = RenderDevice.INSTANCE.createCommandList()) {
			packs.forEach(pack -> pack.delete(commands));
		}
		packs.clear();
		sight.close();
		shade.close();
	}
}
