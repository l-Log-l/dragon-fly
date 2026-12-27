package dev.dragonfly.client.sodium;

import net.caffeinemc.mods.sodium.client.world.cloned.ClonedChunkSection;
import net.caffeinemc.mods.sodium.client.world.cloned.ClonedChunkSectionCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import org.jspecify.annotations.Nullable;

/** Снимки секций двора для рабочих. Вокруг конструкции чанков нет, и вместо них — одна на всех пустая секция под чистым небом. */
final class Copies extends ClonedChunkSectionCache {
	private final ClientLevel level;
	private @Nullable ClonedChunkSection nothing;

	Copies(ClientLevel level) {
		super(level);
		this.level = level;
	}

	@Override
	public @Nullable ClonedChunkSection acquire(int x, int y, int z) {
		if (level.getChunkSource().getChunkNow(x, z) != null) {
			return super.acquire(x, y, z);
		}
		if (nothing == null) {
			nothing = new ClonedChunkSection(level, level.getChunk(x, z), null, SectionPos.of(x, y, z));
		}
		return nothing;
	}
}
