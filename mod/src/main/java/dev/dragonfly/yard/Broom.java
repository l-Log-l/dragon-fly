package dev.dragonfly.yard;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import net.minecraft.world.level.chunk.storage.IOWorker;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.SectionStorage;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;

/**
 * Стирает с диска место двора, на котором больше ничего нет. Игра чанки никогда не удаляет, и каждый обломок оставлял бы по три файла
 * навсегда. Регионы у мест не общие, поэтому стираются файлы целиком — в том же потоке и в той же очереди, где игра их пишет.
 */
public final class Broom {
	private Broom() {
	}

	/** Выгружены ли эти чанки вместе со всеми, кто в них был. */
	public static boolean idle(ServerLevel level, List<Long> columns) {
		ChunkMap chunks = level.getChunkSource().chunkMap;
		for (long column : columns) {
			if (chunks.getUpdatingChunkIfPresent(column) != null || chunks.pendingUnloads.containsKey(column) || level.areEntitiesLoaded(column)) {
				return false;
			}
		}
		return true;
	}

	/** Стирает чанки, блоки, существ и всё, что игра помнит о них. Завершается, когда файлов больше нет. */
	public static CompletableFuture<Void> sweep(ServerLevel level, List<Long> columns) {
		ChunkMap chunks = level.getChunkSource().chunkMap;
		PoiManager places = level.getPoiManager();
		for (long column : columns) {
			chunks.chunkTypeCache.remove(column);
			places.dirtyChunks.remove(column);
			places.loadedChunks.remove(column);
			((SectionStorage<?, ?>) places).loadedChunks.remove(column);
			for (int y = level.getMinSectionY(); y <= level.getMaxSectionY(); y++) {
				places.storage.remove(SectionPos.asLong(ChunkPos.getX(column), y, ChunkPos.getZ(column)));
			}
		}
		CompletableFuture<Void> creatures = CompletableFuture.completedFuture(null);
		if (level.entityManager.permanentStorage instanceof EntityStorage storage) {
			columns.forEach(storage.emptyChunks::remove);
			creatures = erase(storage.simpleRegionStorage, columns);
		}
		return CompletableFuture.allOf(erase(chunks, columns), erase(places.simpleRegionStorage, columns), creatures);
	}

	private static CompletableFuture<Void> erase(SimpleRegionStorage storage, List<Long> columns) {
		LongSet regions = new LongOpenHashSet();
		for (long column : columns) {
			regions.add(region(ChunkPos.getX(column), ChunkPos.getZ(column)));
		}
		IOWorker worker = storage.worker;
		return worker.submitThrowingTask(() -> {
			worker.pendingWrites.entrySet().removeIf(write -> regions.contains(region(write.getKey().x, write.getKey().z)) && write.getValue().result.complete(null));
			Path folder = worker.storage.folder;
			for (long region : regions) {
				close(worker.storage.regionCache.remove(region));
				Files.deleteIfExists(folder.resolve("r." + ChunkPos.getX(region) + "." + ChunkPos.getZ(region) + ".mca"));
			}
			for (long column : columns) {
				// слишком большой чанк лежит отдельно от своего региона
				Files.deleteIfExists(folder.resolve("c." + ChunkPos.getX(column) + "." + ChunkPos.getZ(column) + ".mcc"));
			}
			return null;
		});
	}

	private static void close(RegionFile file) throws IOException {
		if (file != null) {
			file.close();
		}
	}

	private static long region(int chunkX, int chunkZ) {
		return ChunkPos.asLong(chunkX >> 5, chunkZ >> 5);
	}
}
