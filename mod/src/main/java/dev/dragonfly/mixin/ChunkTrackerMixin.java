package dev.dragonfly.mixin;

import dev.dragonfly.yard.Yard;
import net.minecraft.server.level.ChunkTracker;
import net.minecraft.server.level.LoadingChunkTracker;
import net.minecraft.server.level.SimulationChunkTracker;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Чанк двора сам по себе. Вокруг обычного чанка игра держит ещё тринадцать колец: их ждёт генератор и просит свет. Во дворе генератора
 * нет, а свет через край переносит {@link dev.dragonfly.yard.Border}, поэтому обломку хватает одного чанка вместо 729.
 */
@Mixin({LoadingChunkTracker.class, SimulationChunkTracker.class})
abstract class ChunkTrackerMixin extends ChunkTracker {
	private ChunkTrackerMixin(int levels, int queue, int map) {
		super(levels, queue, map);
	}

	@Override
	protected int computeLevelFromNeighbor(long from, long to, int fromLevel) {
		return from != ChunkPos.INVALID_CHUNK_POS && Yard.containsChunk(ChunkPos.getX(to)) ? levelCount - 1 : super.computeLevelFromNeighbor(from, to, fromLevel);
	}
}
