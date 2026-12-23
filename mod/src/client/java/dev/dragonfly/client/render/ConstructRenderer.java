package dev.dragonfly.client.render;

import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.client.mixin.BlockEntityRenderDispatcherAccessor;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.SortedSet;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.PrioritizeChunkUpdates;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DynamicUniforms;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.SectionBuffers;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.BlockDestructionProgress;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;

/**
 * Показывает конструкции в одном проходе с миром. В этой версии игры у каждой секции своя матрица, поэтому повёрнутая секция
 * рисуется той же командой, что и обычная: общие шейдеры, туман и порядок прозрачного.
 */
public final class ConstructRenderer {
	/** Сколько времени кадра можно потратить на сборку секций на месте, нс. */
	private static final long BUDGET = 6_000_000;

	private static ConstructRenderer instance;

	private final Minecraft minecraft = Minecraft.getInstance();
	private final MeshBuilder builder = new MeshBuilder(minecraft);
	private final List<ConstructModel> models = new ArrayList<>();
	private List<Ghost> ghosts = List.of();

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
		ClientConstructs.of(level).all().forEach(construct -> construct.model.reset());
		ClientConstructs.of(level).ghosts().forEach(Ghost::close);
	}

	// кадр

	/** Начало кадра: позы, глаз, что попало в кадр. */
	public void look(ClientLevel level, Camera camera, Frustum frustum, ViewArea area) {
		models.clear();
		for (ClientConstruct construct : ClientConstructs.of(level).all()) {
			construct.model.look(camera.position(), frustum);
			models.add(construct.model);
		}
		ghosts = ClientConstructs.of(level).ghosts();
		for (Ghost ghost : ghosts) {
			ghost.look(camera.position(), frustum, area);
			models.add(ghost.construct.model);
		}
		models.sort(Comparator.comparingDouble(model -> model.distance));
	}

	/** Мир показал досчитанные сетки, а новых ещё не заказал. */
	public void settle() {
		ghosts.forEach(Ghost::settle);
	}

	/** Показывает досчитанные сетки и заказывает новые, сначала ближние. */
	public void build() {
		builder.finish();
		PrioritizeChunkUpdates order = minecraft.options.prioritizeChunkUpdates().get();
		long deadline = System.nanoTime() + BUDGET;
		RenderRegionCache cache = null;
		for (ConstructModel model : models) {
			if (model.stale() && builder.ready()) {
				if (cache == null) {
					cache = new RenderRegionCache();
				}
				model.build(builder, cache, order != PrioritizeChunkUpdates.NONE, order == PrioritizeChunkUpdates.NEARBY, deadline);
			}
			model.sort(builder);
		}
	}

	private record Clear(double distance, RenderPass.Draw<GpuBufferSlice[]> draw) {
	}

	/** Добавляет секции конструкций к секциям мира, которые сейчас будут нарисованы. */
	public ChunkSectionsToRender draw(ChunkSectionsToRender world, Matrix4fc view, Vec3 camera, List<SectionRenderDispatcher.RenderSection> visible) {
		EnumMap<ChunkSectionLayer, List<RenderPass.Draw<GpuBufferSlice[]>>> draws = world.drawsPerLayer();
		List<DynamicUniforms.ChunkSectionInfo> infos = new ArrayList<>();
		for (ConstructModel model : models) {
			for (SectionModel section : model.seen) {
				if (section.mesh != null) {
					infos.add(place(model, section, view, camera, world.textureView().getWidth(0), world.textureView().getHeight(0)));
				}
			}
		}
		if (infos.isEmpty()) {
			return world;
		}
		GpuBufferSlice[] placed = RenderSystem.getDynamicUniforms().writeChunkSections(infos.toArray(new DynamicUniforms.ChunkSectionInfo[0]));
		int next = 0, indices = world.maxIndicesRequired();
		List<Clear> clear = new ArrayList<>();
		for (ConstructModel model : models) {
			for (SectionModel section : model.seen) {
				if (section.mesh == null) {
					continue;
				}
				GpuBufferSlice info = placed[next++];
				for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
					SectionBuffers buffers = section.mesh.getBuffers(layer);
					if (buffers == null) {
						continue;
					}
					if (buffers.getIndexBuffer() == null) {
						indices = Math.max(indices, buffers.getIndexCount());
					}
					RenderPass.Draw<GpuBufferSlice[]> draw = new RenderPass.Draw<>(0, buffers.getVertexBuffer(), buffers.getIndexBuffer(),
							buffers.getIndexBuffer() == null ? null : buffers.getIndexType(), 0, buffers.getIndexCount(),
							(ignored, uniforms) -> uniforms.upload("ChunkSection", info));
					if (layer == ChunkSectionLayer.TRANSLUCENT) {
						clear.add(new Clear(model.eye.distanceToSqr(section.x + 8, section.y + 8, section.z + 8), draw));
					} else {
						draws.get(layer).add(draw);
					}
				}
			}
		}
		if (!clear.isEmpty()) {
			mix(draws.get(ChunkSectionLayer.TRANSLUCENT), clear, camera, visible);
		}
		return new ChunkSectionsToRender(world.textureView(), draws, indices, world.chunkSectionInfos());
	}

	/**
	 * Матрица секции. Шейдер мира складывает место вершины из целого номера блока и доли, на которую от него отступил глаз; целое
	 * расстояние до секции уходит туда, остаток и поворот — в матрицу.
	 */
	private static DynamicUniforms.ChunkSectionInfo place(ConstructModel model, SectionModel section, Matrix4fc view, Vec3 camera, int width, int height) {
		int blockX = Mth.floor(camera.x), blockY = Mth.floor(camera.y), blockZ = Mth.floor(camera.z);
		double x = section.x - model.eye.x - blockX + camera.x;
		double y = section.y - model.eye.y - blockY + camera.y;
		double z = section.z - model.eye.z - blockZ + camera.z;
		int wholeX = Mth.floor(x), wholeY = Mth.floor(y), wholeZ = Mth.floor(z);
		Matrix4f matrix = new Matrix4f(view).rotate(new Quaternionf(model.frame.turn())).translate((float) (x - wholeX), (float) (y - wholeY), (float) (z - wholeZ));
		return new DynamicUniforms.ChunkSectionInfo(matrix, blockX + wholeX, blockY + wholeY, blockZ + wholeZ, 1, width, height);
	}

	/** Прозрачные секции мира идут от ближних к дальним (рисуют их с конца); каждая секция конструкции встаёт на своё место среди них. */
	private static void mix(List<RenderPass.Draw<GpuBufferSlice[]>> world, List<Clear> clear, Vec3 camera, List<SectionRenderDispatcher.RenderSection> visible) {
		double[] distances = new double[world.size()];
		int count = 0;
		for (SectionRenderDispatcher.RenderSection section : visible) {
			if (section.getSectionMesh().getBuffers(ChunkSectionLayer.TRANSLUCENT) != null) {
				if (count == distances.length) {
					break;
				}
				distances[count++] = section.getBoundingBox().getCenter().distanceToSqr(camera);
			}
		}
		clear.sort(Comparator.comparingDouble(Clear::distance).reversed());
		for (Clear one : clear) {
			int nearer = 0;
			for (int i = 0; i < count; i++) {
				if (distances[i] < one.distance) {
					nearer++;
				}
			}
			world.add(nearer, one.draw);
		}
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
				if (section.mesh != null) {
					for (BlockEntity entity : section.mesh.getRenderableBlockEntities()) {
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

	public void submitBlockEntities(BlockEntityRenderDispatcher dispatcher, PoseStack poses, SubmitNodeCollector nodes, CameraRenderState camera) {
		for (ConstructModel model : models) {
			if (model.blockEntities.isEmpty()) {
				continue;
			}
			CameraRenderState own = yardCamera(model.construct, camera);
			poses.pushPose();
			enter(poses, model.frame, camera.pos);
			for (BlockEntityRenderState state : model.blockEntities) {
				BlockPos at = state.blockPos;
				poses.pushPose();
				poses.translate(at.getX() - model.construct.zero.getX(), at.getY() - model.construct.zero.getY(), at.getZ() - model.construct.zero.getZ());
				dispatcher.submit(state, poses, nodes, own);
				poses.popPose();
			}
			poses.popPose();
		}
	}

	/** Дальше рисуют в осях конструкции, от её нуля. */
	public static void enter(PoseStack poses, Frame frame, Vec3 camera) {
		poses.translate(frame.x - camera.x, frame.y - camera.y, frame.z - camera.z);
		poses.mulPose(new Quaternionf(frame.turn()));
	}

	/** Тот же глаз, но в координатах двора: так блок-сущности видят его рядом с собой. */
	private static CameraRenderState yardCamera(ClientConstruct construct, CameraRenderState camera) {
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

	public interface Draw {
		void draw(CameraRenderState camera, double x, double y, double z);
	}

	/** Рамка на корабле рисуется в его осях, узел поводка и спящий — в мире, но с креном корабля. */
	public static void submitEntity(@Nullable ClientConstruct construct, EntityRenderState state, PoseStack poses, CameraRenderState camera, Draw draw) {
		Quaternionf lean = Lean.of(state);
		if (construct != null) {
			BlockPos zero = construct.zero;
			poses.pushPose();
			enter(poses, construct.frame(), camera.pos);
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
