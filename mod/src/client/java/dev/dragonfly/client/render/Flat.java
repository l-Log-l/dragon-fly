package dev.dragonfly.client.render;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BlockModelPart;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Помечает в готовой сетке грани, которые игра не затеняет: факелы, цветы, огонь. Остальные шейдер затеняет заново — по тому, куда они
 * смотрят в мире, — а у этих и поворачивать нечего. Метка — нормаль вдвое короче.
 */
final class Flat {
	private static final VertexFormat FORMAT = DefaultVertexFormat.BLOCK;
	private static final int STRIDE = FORMAT.getVertexSize(), NORMAL = FORMAT.getOffset(VertexFormatElement.NORMAL);
	/** По состоянию блока: стороны, грани которых у его модели не затеняются. */
	private static final Map<BlockState, Integer> SIDES = new ConcurrentHashMap<>();

	private Flat() {
	}

	/** Сменились ресурсы. */
	static void forget() {
		SIDES.clear();
	}

	static void mark(SectionCompiler.Results results, RenderSectionRegion region, SectionPos section) {
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
		for (MeshData mesh : results.renderedLayers.values()) {
			ByteBuffer bytes = mesh.vertexBuffer();
			for (int quad = 0; quad < mesh.drawState().vertexCount() / 4; quad++) {
				int one = bytes.position() + quad * 4 * STRIDE, opposite = one + 2 * STRIDE;
				float x = bytes.get(one + NORMAL) / 127f, y = bytes.get(one + NORMAL + 1) / 127f, z = bytes.get(one + NORMAL + 2) / 127f;
				at.set(section.minBlockX() + cell(bytes, one, opposite, 0, x), section.minBlockY() + cell(bytes, one, opposite, 4, y), section.minBlockZ() + cell(bytes, one, opposite, 8, z));
				int sides = section.x() == at.getX() >> 4 && section.y() == at.getY() >> 4 && section.z() == at.getZ() >> 4 ? sides(region.getBlockState(at)) : 0;
				if (sides != 0 && (sides >> Direction.getApproximateNearest(x, y, z).ordinal() & 1) != 0) {
					for (int i = 0; i < 12; i++) {
						int part = one + i / 3 * STRIDE + NORMAL + i % 3;
						bytes.put(part, (byte) (bytes.get(part) / 2));
					}
				}
			}
		}
	}

	/** Клетка, чей блок нарисовал эту грань: чуть внутрь от её середины. */
	private static int cell(ByteBuffer bytes, int one, int opposite, int axis, float normal) {
		return (int) Math.floor((bytes.getFloat(one + axis) + bytes.getFloat(opposite + axis)) / 2 - normal * 0.01f);
	}

	private static int sides(BlockState state) {
		Integer known = SIDES.get(state);
		if (known == null) {
			known = 0;
			for (BlockModelPart part : Minecraft.getInstance().getBlockRenderer().getBlockModel(state).collectParts(RandomSource.create(0))) {
				for (int side = 0; side <= 6; side++) {
					for (BakedQuad quad : part.getQuads(side == 6 ? null : Direction.values()[side])) {
						known |= quad.shade() ? 0 : 1 << quad.direction().ordinal();
					}
				}
			}
			SIDES.put(state, known);
		}
		return known;
	}
}
