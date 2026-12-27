package dev.dragonfly.gametest.client;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/** Дособрана ли картинка мира. */
final class Drawn {
	/** Столько тиков подряд очередь должна быть пуста: Sodium ставит в неё секции не сразу, и пустая она бывает и посреди работы. */
	private static final int CALM = 10, MOST = 1200;

	private Drawn() {
	}

	static boolean now(Minecraft client) {
		return arrived(client) && client.levelRenderer.hasRenderedAllSections();
	}

	/** Пришли ли все чанки, какие видно: без последних край мира на снимке ещё пустой. */
	private static boolean arrived(Minecraft client) {
		int far = client.options.getEffectiveRenderDistance();
		ChunkPos here = client.player.chunkPosition();
		for (int x = here.x - far; x <= here.x + far; x++) {
			for (int z = here.z - far; z <= here.z + far; z++) {
				if (client.level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false) == null) {
					return false;
				}
			}
		}
		return true;
	}

	/** Ждёт, пока мир не будет нарисован весь. */
	static void await(ClientGameTestContext context) {
		for (int calm = 0, ticks = 0; calm < CALM; ticks++) {
			Deck.check(ticks < MOST, "мир так и не нарисован");
			context.waitTick();
			calm = context.computeOnClient(Drawn::now) ? calm + 1 : 0;
		}
	}
}
