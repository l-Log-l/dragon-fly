package dev.dragonfly.client.render;

import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.dragonfly.api.client.ClientConstructEvents;
import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.client.light.Shine;
import dev.dragonfly.client.light.ShipShader;
import dev.dragonfly.client.mixin.BlockEntityRenderDispatcherAccessor;
import dev.dragonfly.client.sodium.SodiumTerrain;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.SortedSet;
import java.util.function.Predicate;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.PrioritizeChunkUpdates;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DynamicUniforms;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.ItemFrameRenderState;
import net.minecraft.client.renderer.entity.state.PaintingRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.BlockDestructionProgress;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;

/**
 * Показывает конструкции в одном проходе с миром. В этой версии игры у каждой секции своя матрица, поэтому повёрнутая секция
 * рисуется той же командой, что и обычная: общие шейдеры, туман и порядок прозрачного. Sodium рисует мир сам, и там конструкции идут сразу
 * следом за каждым его слоем.
 */
public final class ConstructRenderer {
	/** Сколько времени кадра можно потратить на сборку секций на месте, нс. */
	private static final long BUDGET = 6_000_000;
	/** Больше новых секций разом на месте не собирают: рабочие покажут их раньше, чем кадр дойдёт до последней. */
	private static final int FEW = 16;

	private static ConstructRenderer instance;

	private final Minecraft minecraft = Minecraft.getInstance();
	private final MeshBuilder builder = new MeshBuilder(minecraft);
	/** Кто собирает сетки конструкций и у кого они лежат. Рыхлые, на время волны, — всегда у {@link #builder}. */
	private Meshes meshes = builder;
	private final List<ConstructModel> models = new ArrayList<>();
	private List<Ghost> ghosts = List.of();
	private Swaps swaps = new Swaps();
	/** Часы этого кадра: по ним идут волны. */
	private double now;
	/** Что видно в этом проходе: из глаза или с солнца. */
	private Frustum sight;

	private ConstructRenderer() {
	}

	public static ConstructRenderer get() {
		if (instance == null) {
			instance = new ConstructRenderer();
		}
		return instance;
	}

	// что сменилось

	/** Секция двора устарела. */
	public void dirty(ClientLevel level, int x, int y, int z, boolean byPlayer) {
		ClientConstruct construct = ClientConstructs.of(level).onPlot(Yard.plotOfChunk(x, z));
		if (construct != null) {
			construct.model.dirty(x, y, z, byPlayer);
		}
	}

	/** Сменились настройки или ресурсы: всё собрать заново. */
	public void reset(ClientLevel level) {
		ClientConstructs.of(level).swaps().forEach(Swap::show);
		ClientConstructs.of(level).all().forEach(construct -> construct.model.reset());
		ClientConstructs.of(level).ghosts().forEach(Ghost::close);
		Flat.forget();
	}

	// кадр

	/**
	 * Начало кадра: мир ещё не решил, что в нём покажет. Картинку меняют здесь, раньше него, — тогда и блоки, и ставшая из них конструкция
	 * сменятся в одном кадре, кто бы мир ни рисовал.
	 */
	public void start(ClientLevel level, Camera camera, Terrain terrain) {
		now = ClientConstructs.of(level).now();
		swaps = ClientConstructs.of(level).swaps();
		swaps.finish(now);
		SectionPos eye = SectionPos.of(camera.position());
		int far = minecraft.options.getEffectiveRenderDistance();
		swaps.forEach(swap -> swap.start(terrain, eye, far, now));
		ghosts = ClientConstructs.of(level).ghosts();
		ghosts.forEach(ghost -> ghost.start(terrain));
	}

	/**
	 * Тени, если их рисует шейдер-пак: солнце смотрит на мир раньше глаза, ещё до {@link #start}. И мир, и конструкции оно видит с теми
	 * сетками, что показал прошлый кадр, но стоят они уже так, как в этом.
	 */
	public void shade(ClientLevel level, Camera camera, Frustum sun) {
		gather(level, camera, sun, ClientConstructs.of(level).ghosts());
		meshes.muster(true);
		for (ConstructModel model : models) {
			if (model.shines) {
				for (Piece piece : model.shadows()) {
					meshes.show(new Shown(piece, model.frame, model.construct.zero, model.eye, 0, 0));
				}
			}
		}
		meshes.send();
	}

	/** Позы, глаз, что попало в кадр. */
	public void look(ClientLevel level, Camera camera, Frustum frustum) {
		gather(level, camera, frustum, ghosts);
		models.sort(Comparator.comparingDouble(model -> model.distance));
	}

	private void gather(ClientLevel level, Camera camera, Frustum frustum, List<Ghost> ghosts) {
		sight = frustum;
		Meshes next = Terrain.SODIUM ? SodiumTerrain.meshes(builder) : builder;
		if (next != meshes) {
			meshes = next;
			reset(level);
		}
		models.clear();
		for (ClientConstruct construct : ClientConstructs.of(level).all()) {
			construct.model.look(camera.position(), frustum);
			models.add(construct.model);
		}
		for (Ghost ghost : ghosts) {
			ghost.look(camera.position(), frustum);
			models.add(ghost.construct.model);
		}
	}

	/** Мир показал досчитанные сетки, а новых ещё не заказал. */
	public void settle() {
		ghosts.forEach(Ghost::settle);
		swaps.forEach(Swap::settle);
	}

	/** Показывает досчитанные сетки и заказывает новые, сначала ближние. */
	public void build() {
		builder.finish();
		if (meshes != builder) {
			meshes.finish();
		}
		PrioritizeChunkUpdates order = minecraft.options.prioritizeChunkUpdates().get();
		long deadline = System.nanoTime() + BUDGET;
		boolean few = models.stream().mapToInt(ConstructModel::left).sum() <= FEW;
		for (ConstructModel model : models) {
			if (model.stale()) {
				model.build(meshes, few, order != PrioritizeChunkUpdates.NONE, order == PrioritizeChunkUpdates.NEARBY, deadline);
			}
			model.loosen(builder, now);
			model.sort(meshes);
		}
		meshes.start();
		swaps.forEach(swap -> swap.build(builder.regions(), deadline));
	}

	/** Добавляет секции конструкций к секциям мира, которые сейчас будут нарисованы, и отдаёт нашему шейдеру те, до которых достаёт их свет. */
	public ChunkSectionsToRender draw(ClientLevel level, ChunkSectionsToRender world, Matrix4fc view, Vec3 camera, List<SectionRenderDispatcher.RenderSection> visible) {
		meshes.muster(false);
		List<ConstructModel> here = models.stream().filter(model -> model.shines).toList();
		if (here.isEmpty()) {
			Shine.rest();
			return world;
		}
		Shine shine = Shine.get().start(camera) ? Shine.get() : null;
		int[] numbers = here.stream().mapToInt(model -> shine == null ? 0 : shine.add(model.construct)).toArray();

		// сначала всё записывается, потом одним куском уходит на видеокарту, и только тогда известно, что подставлять при рисовании
		SectionQueue queue = new SectionQueue(Terrain.SODIUM ? SectionQueue.nothing(world.textureView()) : world, shine);
		queue.world(visible, camera);
		boolean works = ShipShader.works();
		List<Shown> rest = new ArrayList<>();
		IntArrayList lights = new IntArrayList();
		List<DynamicUniforms.ChunkSectionInfo> infos = new ArrayList<>();
		for (int i = 0; i < numbers.length; i++) {
			ConstructModel model = here.get(i);
			int number = numbers[i];
			for (Piece piece : model.pieces(meshes, number != 0)) {
				Shown part = new Shown(piece, model.frame, model.construct.zero, model.eye, number, number == 0 ? model.ambient() : shine.near(number, piece));
				if (!meshes.show(part)) {
					rest.add(part);
					lights.add(number == 0 || !works ? -1 : shine.own(part));
					infos.add(place(part, view, camera, world.textureView().getWidth(0), world.textureView().getHeight(0)));
				}
			}
		}
		GpuBufferSlice[] placed = RenderSystem.getDynamicUniforms().writeChunkSections(infos.toArray(new DynamicUniforms.ChunkSectionInfo[0]));
		GpuBufferSlice[] lit = shine == null ? new GpuBufferSlice[0] : shine.send(level);
		meshes.send();
		for (int i = 0; i < rest.size(); i++) {
			queue.add(rest.get(i), placed[i], lights.getInt(i));
		}
		ChunkSectionsToRender all = queue.finish(lit);
		if (!Terrain.SODIUM) {
			return all;
		}
		if (!rest.isEmpty()) {
			((SectionQueue.Holder) (Object) world).dragonfly$then(all);
		}
		return world;
	}

	/**
	 * Матрица секции. Шейдер мира складывает место вершины из целого номера блока и доли, на которую от него отступил глаз; целое
	 * расстояние до секции уходит туда, остаток и поворот — в матрицу.
	 */
	private static DynamicUniforms.ChunkSectionInfo place(Shown part, Matrix4fc view, Vec3 camera, int width, int height) {
		int blockX = Mth.floor(camera.x), blockY = Mth.floor(camera.y), blockZ = Mth.floor(camera.z);
		double x = part.piece().x() - part.eye().x - blockX + camera.x;
		double y = part.piece().y() - part.eye().y - blockY + camera.y;
		double z = part.piece().z() - part.eye().z - blockZ + camera.z;
		int wholeX = Mth.floor(x), wholeY = Mth.floor(y), wholeZ = Mth.floor(z);
		Matrix4f matrix = new Matrix4f(view).rotate(new Quaternionf(part.frame().turn())).translate((float) (x - wholeX), (float) (y - wholeY), (float) (z - wholeZ));
		return new DynamicUniforms.ChunkSectionInfo(matrix, blockX + wholeX, blockY + wholeY, blockZ + wholeZ, 1, width, height);
	}

	// блок-сущности

	/**
	 * Собирает блок-сущности: сундуки, таблички, механизмы.
	 *
	 * @param cracks какие блоки сейчас ломают
	 */
	public void extractBlockEntities(ClientLevel level, BlockEntityRenderDispatcher dispatcher, float part, Long2ObjectMap<SortedSet<BlockDestructionProgress>> cracks) {
		BlockEntityRenderDispatcherAccessor eyes = (BlockEntityRenderDispatcherAccessor) dispatcher;
		Vec3 camera = eyes.dragonfly$camera();
		for (ConstructModel model : models) {
			model.blockEntities.clear();
			if (model.seen.isEmpty()) {
				continue;
			}
			// видна ли блок-сущность, решает расстояние до глаза, а она стоит во дворе
			eyes.dragonfly$camera(model.yardEye);
			for (SectionModel section : model.seen) {
				if (section.mesh() != null) {
					for (BlockEntity entity : section.mesh().blockEntities()) {
						extract(model, dispatcher, entity, part, crumbling(model, entity.getBlockPos(), cracks, camera));
					}
				}
			}
		}
		for (BlockEntity entity : level.getGloballyRenderedBlockEntities()) {
			if (Yard.contains(entity.getBlockPos())) {
				ClientConstruct construct = ClientConstructs.of(level).at(entity.getBlockPos().getX(), entity.getBlockPos().getZ());
				if (construct != null) {
					eyes.dragonfly$camera(construct.model.yardEye);
					extract(construct.model, dispatcher, entity, part, null);
				}
			}
		}
		eyes.dragonfly$camera(camera);
	}

	private static ModelFeatureRenderer.@Nullable CrumblingOverlay crumbling(ConstructModel model, BlockPos pos, Long2ObjectMap<SortedSet<BlockDestructionProgress>> cracks, Vec3 camera) {
		SortedSet<BlockDestructionProgress> here = cracks.get(pos.asLong());
		if (here == null || here.isEmpty()) {
			return null;
		}
		PoseStack poses = new PoseStack();
		enter(poses, model.frame, camera);
		poses.translate(pos.getX() - model.construct.zero.getX(), pos.getY() - model.construct.zero.getY(), pos.getZ() - model.construct.zero.getZ());
		return new ModelFeatureRenderer.CrumblingOverlay(here.last().getProgress(), poses.last());
	}

	private static void extract(ConstructModel model, BlockEntityRenderDispatcher dispatcher, BlockEntity entity, float part, ModelFeatureRenderer.@Nullable CrumblingOverlay cracks) {
		if (!entity.isRemoved()) {
			BlockEntityRenderState state = dispatcher.tryExtractRenderState(entity, part, cracks);
			if (state != null) {
				model.blockEntities.add(state);
			}
		}
	}

	/** @param which какие из них нужны */
	public void submitBlockEntities(BlockEntityRenderDispatcher dispatcher, PoseStack poses, SubmitNodeCollector nodes, CameraRenderState camera, Predicate<BlockEntityRenderState> which) {
		for (ConstructModel model : models) {
			if (model.blockEntities.isEmpty()) {
				continue;
			}
			CameraRenderState own = yardCamera(model.construct, camera);
			poses.pushPose();
			enter(poses, model.frame, camera.pos);
			for (BlockEntityRenderState state : model.blockEntities) {
				if (!which.test(state)) {
					continue;
				}
				BlockPos at = state.blockPos;
				poses.pushPose();
				poses.translate(at.getX() - model.construct.zero.getX(), at.getY() - model.construct.zero.getY(), at.getZ() - model.construct.zero.getZ());
				model.ride(poses, at, now);
				dispatcher.submit(state, poses, nodes, own);
				poses.popPose();
			}
			poses.popPose();
		}
	}

	/** Своё рисуют моды. */
	public void sketch(ClientLevel level, PoseStack poses, SubmitNodeCollector nodes, CameraRenderState camera, boolean shadow) {
		ClientConstructs constructs = ClientConstructs.of(level);
		ClientConstructEvents.DRAW.invoker().draw(new Sketch(constructs, poses.last(), nodes, camera, sight, constructs.part(), shadow));
	}

	/** Дальше рисуют в осях конструкции, от её нуля. */
	public static void enter(PoseStack poses, Frame frame, Vec3 camera) {
		poses.translate(frame.x - camera.x, frame.y - camera.y, frame.z - camera.z);
		poses.mulPose(new Quaternionf(frame.turn()));
	}

	/** Тот же глаз, но в координатах двора: так блок-сущности видят его рядом с собой. */
	static CameraRenderState yardCamera(ClientConstruct construct, CameraRenderState camera) {
		CameraRenderState own = turned(camera, new Quaternionf(construct.frame().turn()));
		own.pos = construct.toYard(camera.pos);
		own.blockPos = BlockPos.containing(own.pos);
		own.entityPos = construct.toYard(camera.entityPos);
		return own;
	}

	/** Тот же глаз в повёрнутых осях: имена и огонь, которые всегда лицом к нему, так и останутся. */
	private static CameraRenderState turned(CameraRenderState camera, Quaternionf turn) {
		CameraRenderState own = new CameraRenderState();
		own.pos = camera.pos;
		own.blockPos = camera.blockPos;
		own.entityPos = camera.entityPos;
		own.orientation = turn.conjugate(new Quaternionf()).mul(camera.orientation);
		own.initialized = camera.initialized;
		return own;
	}

	// существа двора

	public interface Sight {
		boolean sees(double x, double y, double z);
	}

	/** Далеко ли до жителя двора, игра меряет от глаза, а тот в мире. */
	public static boolean near(@Nullable ClientLevel level, Entity entity, double x, double y, double z, Sight sight) {
		if (level == null || !Yard.contains(entity.getX())) {
			return sight.sees(x, y, z);
		}
		ClientConstruct construct = ClientConstructs.of(level).at(entity.blockPosition().getX(), entity.blockPosition().getZ());
		if (construct == null) {
			return false;
		}
		Vec3 eye = construct.toYard(x, y, z);
		return sight.sees(eye.x, eye.y, eye.z);
	}

	public interface Draw {
		void draw(CameraRenderState camera, double x, double y, double z);
	}

	/** Рамка на корабле рисуется в его осях, узел поводка и спящий — в мире, но с креном корабля. */
	public static void submitEntity(@Nullable ClientLevel level, EntityRenderState state, PoseStack poses, CameraRenderState camera, Draw draw) {
		ClientConstruct construct = level != null && Yard.contains(state.x) ? ClientConstructs.of(level).at(Mth.floor(state.x), Mth.floor(state.z)) : null;
		Quaternionf lean = Lean.of(state);
		if (construct != null) {
			BlockPos zero = construct.zero;
			poses.pushPose();
			enter(poses, construct.frame(), camera.pos);
			Direction side = state instanceof ItemFrameRenderState frame ? frame.direction : state instanceof PaintingRenderState painting ? painting.direction : null;
			if (side != null) {
				// волна уносит её вместе со стеной, на которой она висит
				BlockPos wall = BlockPos.containing(state.x, state.y, state.z).relative(side.getOpposite()), at = wall.subtract(zero);
				poses.translate(at.getX(), at.getY(), at.getZ());
				construct.model.ride(poses, wall, get().now);
				poses.translate(-at.getX(), -at.getY(), -at.getZ());
			}
			draw.draw(yardCamera(construct, camera), state.x - zero.getX(), state.y - zero.getY(), state.z - zero.getZ());
			poses.popPose();
		} else if (lean != null) {
			poses.pushPose();
			poses.translate(state.x - camera.pos.x, state.y - camera.pos.y, state.z - camera.pos.z);
			poses.mulPose(lean);
			draw.draw(turned(camera, lean), 0, 0, 0);
			poses.popPose();
		} else {
			draw.draw(camera, state.x - camera.pos.x, state.y - camera.pos.y, state.z - camera.pos.z);
		}
	}
}
