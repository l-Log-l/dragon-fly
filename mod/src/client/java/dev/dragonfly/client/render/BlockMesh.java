package dev.dragonfly.client.render;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import java.util.List;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionBuffers;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.client.renderer.chunk.TranslucencyPointOfView;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Блоки секции, собранные самой игрой: сетка та же, что у секций мира. */
final class BlockMesh implements GameMesh {
	private static final ChunkSectionLayer[] LAYERS = ChunkSectionLayer.values();
	/** Прозрачное вплотную к глазам упорядочивают при каждом шаге, квадрат расстояния до середины секции. */
	private static final double CLOSE = 24 * 24;

	private final long node;
	private final CompiledSectionMesh mesh;
	/** Блок двора, из которого смотрели, когда упорядочивали прозрачные грани. */
	private BlockPos sortedFrom;

	BlockMesh(long node, SectionCompiler.Results results, Vec3 eye) {
		this.node = node;
		mesh = new CompiledSectionMesh(TranslucencyPointOfView.of(eye, node), results);
		sortedFrom = BlockPos.containing(eye);
		results.renderedLayers.forEach((layer, data) -> {
			try (data) {
				mesh.uploadMeshLayer(layer, data, node);
			}
		});
	}

	@Override
	public List<BlockEntity> blockEntities() {
		return mesh.getRenderableBlockEntities();
	}

	@Override
	public boolean unsorted(Vec3 eye) {
		if (!mesh.hasTranslucentGeometry() || BlockPos.containing(eye).equals(sortedFrom)) {
			return false;
		}
		TranslucencyPointOfView view = TranslucencyPointOfView.of(eye, node);
		return SectionPos.of(node).center().distToCenterSqr(eye) < CLOSE || view.isAxisAligned() || mesh.isDifferentPointOfView(view);
	}

	/** По чему упорядочивают её прозрачные грани; {@code null} — нечего. */
	MeshData.@Nullable SortState sorting(Vec3 eye) {
		sortedFrom = BlockPos.containing(eye);
		return mesh.getTransparencyState();
	}

	void sorted(ByteBufferBuilder.Result order, Vec3 eye) {
		mesh.uploadLayerIndexBuffer(ChunkSectionLayer.TRANSLUCENT, order, node);
		mesh.setTranslucencyPointOfView(TranslucencyPointOfView.of(eye, node));
	}

	@Override
	public void draw(Sink sink) {
		for (ChunkSectionLayer layer : LAYERS) {
			SectionBuffers buffers = mesh.getBuffers(layer);
			if (buffers != null) {
				sink.add(layer, buffers.getVertexBuffer(), buffers.getIndexBuffer(), buffers.getIndexBuffer() == null ? null : buffers.getIndexType(), 0, buffers.getIndexCount());
			}
		}
	}

	@Override
	public void close() {
		mesh.close();
	}
}
