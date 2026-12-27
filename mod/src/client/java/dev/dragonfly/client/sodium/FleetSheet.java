package dev.dragonfly.client.sodium;

import dev.dragonfly.client.iris.PackInk;
import dev.dragonfly.client.iris.ShaderPack;
import dev.dragonfly.client.render.Piece;
import dev.dragonfly.client.render.Sheet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.caffeinemc.mods.sodium.api.util.ColorARGB;
import net.caffeinemc.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.ChunkBuildBuffers;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.ChunkBuildOutput;
import net.caffeinemc.mods.sodium.client.render.chunk.data.BuiltSectionInfo;
import net.caffeinemc.mods.sodium.client.render.chunk.data.BuiltSectionMeshParts;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.material.DefaultMaterials;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.material.Material;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.SortBehavior;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.data.SharedIndexSorter;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexEncoder;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexType;
import net.caffeinemc.mods.sodium.client.util.NativeBuffer;
import net.minecraft.client.renderer.chunk.VisibilitySet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.material.Fluid;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/** Вода трюма у Sodium: у каждой её секции своё {@link Berth место}, и пока вода в ней есть, оно за ней. */
final class FleetSheet extends Sheet {
	private record Key(Fluid fluid, SectionPos at) {
	}

	private record Part(int x, int y, int z, Berth shown) implements Piece {
	}

	private final Fleet fleet;
	private final BlockPos zero;
	private Map<Key, Berth> berths = new HashMap<>();

	/** @param zero нуль конструкции во дворе */
	FleetSheet(Fleet fleet, BlockPos zero) {
		this.fleet = fleet;
		this.zero = zero;
	}

	@Override
	protected List<Part> weave(List<Batch> batches) {
		Map<Key, Berth> next = new HashMap<>();
		List<Part> parts = new ArrayList<>(batches.size());
		for (Batch batch : batches) {
			Key key = new Key(batch.fluid, SectionPos.of(zero.offset(batch.x, batch.y, batch.z)));
			Berth berth = berths.remove(key);
			if (berth == null) {
				berth = fleet.moor(key.at);
			}
			next.put(key, berth);
			fleet.pour(berth, mesh(berth, batch));
			parts.add(new Part(batch.x, batch.y, batch.z, berth));
		}
		release();
		berths = next;
		return parts;
	}

	private ChunkBuildOutput mesh(Berth berth, Batch batch) {
		Material material = DefaultMaterials.forChunkLayer(batch.layer);
		ChunkVertexType type = fleet.vertices();
		NativeBuffer bytes = new NativeBuffer(batch.quads() * 4 * type.getVertexFormat().getStride());
		batch.trace(new Brush(type.getEncoder(), MemoryUtil.memAddress(bytes.getDirectBuffer()), material.bits(), berth.getSectionIndex(),
				ShaderPack.on() ? new PackInk(batch.fluid.defaultFluidState().createLegacyBlock()) : null));

		// с какой стороны на неё ни смотри, она нужна вся
		int[] sides = ChunkBuildBuffers.makeVertexSegments();
		int any = ModelQuadFacing.UNASSIGNED.ordinal();
		sides[any * 2] = batch.quads() * 4;
		sides[any * 2 + 1] = any;
		BuiltSectionInfo.Builder info = new BuiltSectionInfo.Builder();
		info.addRenderPass(material.pass);
		info.setOcclusionData(new VisibilitySet());
		batch.sprites.forEach(info::addSprite);
		ChunkBuildOutput mesh = new ChunkBuildOutput(berth, fleet.frame(), null, info.build(), Map.of(material.pass, new BuiltSectionMeshParts(bytes, sides)));
		if (material.isTranslucent() && fleet.sorting != SortBehavior.OFF) {
			mesh.setSorter(new SharedIndexSorter(batch.quads()));
		}
		return mesh;
	}

	/** Пишет грани так, как их хранит Sodium. */
	private static final class Brush implements Ink {
		private final ChunkVertexEncoder encoder;
		private final int material, index;
		private final ChunkVertexEncoder.Vertex[] quad = ChunkVertexEncoder.Vertex.uninitializedQuad();
		private final @Nullable PackInk ink;
		private long to;
		private int done;

		/** @param ink что ещё рассказать шейдер-паку, если рисует он */
		Brush(ChunkVertexEncoder encoder, long to, int material, int index, @Nullable PackInk ink) {
			this.ink = ink;
			this.encoder = encoder;
			this.to = to;
			this.material = material;
			this.index = index;
		}

		@Override
		public void vertex(float x, float y, float z, int color, float u, float v, int light, float normalX, float normalY, float normalZ) {
			ChunkVertexEncoder.Vertex.writeVertex(quad[done++], x, y, z, ColorARGB.toABGR(color), 1, u, v, light);
			if (done == quad.length) {
				if (ink != null) {
					ink.mark(quad);
				}
				// она уже затенена так, как лежит в мире
				int mark = SodiumLight.mark(ModelQuadFacing.fromDirection(Direction.getApproximateNearest(normalX, normalY, normalZ)), false, false);
				to = encoder.write(to, material | mark, quad, index);
				done = 0;
			}
		}
	}

	@Override
	protected void release() {
		berths.values().forEach(Berth::close);
		berths.clear();
	}
}
