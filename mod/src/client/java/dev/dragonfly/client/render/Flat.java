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
				int one = bytes.position() + quad * 4 * STRIDE;
				Direction side = cell(bytes, one, section, at);
				int sides = section.x() == at.getX() >> 4 && section.y() == at.getY() >> 4 && section.z() == at.getZ() >> 4 ? sides(region.getBlockState(at)) : 0;
				if ((sides >> side.ordinal() & 1) != 0) {
					for (int i = 0; i < 12; i++) {
						int part = one + i / 3 * STRIDE + NORMAL + i % 3;
						bytes.put(part, (byte) (bytes.get(part) / 2));
					}
				}
			}
		}
	}

	/**
	 * Находит клетку, чей блок нарисовал эту грань: она чуть внутрь от её середины.
	 *
	 * @param first где в сетке первая из её четырёх вершин
	 * @return куда она смотрит
	 */
	static Direction cell(ByteBuffer bytes, int first, SectionPos section, BlockPos.MutableBlockPos at) {
		float x = bytes.get(first + NORMAL), y = bytes.get(first + NORMAL + 1), z = bytes.get(first + NORMAL + 2);
		at.set(section.minBlockX() + cell(bytes, first, x), section.minBlockY() + cell(bytes, first + 4, y), section.minBlockZ() + cell(bytes, first + 8, z));
		return Direction.getApproximateNearest(x, y, z);
	}

	private static int cell(ByteBuffer bytes, int place, float normal) {
		return (int) Math.floor((bytes.getFloat(place) + bytes.getFloat(place + 2 * STRIDE)) / 2 - normal / 127 * 0.01f);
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
