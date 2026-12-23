package dev.dragonfly.construct;

import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.jspecify.annotations.Nullable;

/** Читает блоки мира или конструкции клетка за клеткой. Соседние обычно в той же секции, поэтому она под рукой. */
final class Reader {
	static final BlockState AIR = Blocks.AIR.defaultBlockState();

	private final Level level;
	private final @Nullable Construct ship;
	private int sectionX, sectionY = Integer.MIN_VALUE, sectionZ;
	private @Nullable LevelChunkSection section;

	/** @param ship чьи блоки двора; {@code null} — блоки мира */
	Reader(Level level, @Nullable Construct ship) {
		this.level = level;
		this.ship = ship;
	}

	/** Там, где чанк не загружен, и за пределами высоты пусто. */
	BlockState at(int x, int y, int z) {
		if (sectionX != x >> 4 || sectionY != y >> 4 || sectionZ != z >> 4) {
			sectionX = x >> 4;
			sectionY = y >> 4;
			sectionZ = z >> 4;
			LevelChunk chunk = ship == null ? level.getChunkSource().getChunkNow(sectionX, sectionZ) : ship.chunk(sectionX, sectionZ);
			int index = level.getSectionIndexFromSectionY(sectionY);
			section = chunk == null || index < 0 || index >= chunk.getSectionsCount() || chunk.getSection(index).hasOnlyAir() ? null : chunk.getSection(index);
		}
		return section == null ? AIR : section.getBlockState(x & 15, y & 15, z & 15);
	}
}
