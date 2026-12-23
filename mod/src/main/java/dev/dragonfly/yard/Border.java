package dev.dragonfly.yard;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.lighting.LayerLightEventListener;
import net.minecraft.world.level.lighting.LevelLightEngine;

/**
 * Край чанка двора. Соседи загружаются, когда блоки подошли к самому краю, и к этому времени чанк уже может быть освещён факелом. В новый
 * чанк этот свет сам не войдёт: игра ждёт, что соседи были там раньше.
 */
public final class Border {
	private Border() {
	}

	/** Чанк двора загрузился: впускает в него свет соседей. */
	public static void light(ServerLevel level, LevelChunk fresh) {
		for (Direction side : Direction.Plane.HORIZONTAL) {
			if (level.getChunkSource().getChunkNow(fresh.getPos().x + side.getStepX(), fresh.getPos().z + side.getStepZ()) != null) {
				light(level, fresh, side);
			}
		}
	}

	private static void light(ServerLevel level, LevelChunk fresh, Direction side) {
		LevelLightEngine engine = level.getLightEngine();
		LayerLightEventListener lamps = engine.getLayerListener(LightLayer.BLOCK);
		BlockPos.MutableBlockPos in = new BlockPos.MutableBlockPos(), out = new BlockPos.MutableBlockPos();
		for (int y = level.getMinSectionY(); y <= level.getMaxSectionY(); y++) {
			SectionPos there = SectionPos.of(fresh.getPos().x + side.getStepX(), y, fresh.getPos().z + side.getStepZ());
			DataLayer light = lamps.getDataLayerData(there);
			if (light == null || light.isEmpty()) {
				continue;
			}
			for (int i = 0; i < 256; i++) {
				int along = i & 15;
				// клетка соседа, которая смотрит на новый чанк
				int x = side.getStepX() == 0 ? along : side.getStepX() > 0 ? 0 : 15;
				int z = side.getStepZ() == 0 ? along : side.getStepZ() > 0 ? 0 : 15;
				out.set(there.minBlockX() + x, there.minBlockY() + (i >> 4), there.minBlockZ() + z);
				in.setWithOffset(out, side.getOpposite());
				if (light.get(x, i >> 4, z) - 1 > lamps.getLightValue(in)) {
					engine.checkBlock(in);
				}
			}
		}
	}
}
