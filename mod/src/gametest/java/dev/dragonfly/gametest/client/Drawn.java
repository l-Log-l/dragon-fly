package dev.dragonfly.gametest.client;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;

/** Дособрана ли картинка мира. */
final class Drawn {
	/** Столько тиков подряд очередь должна быть пуста: Sodium ставит в неё секции не сразу, и пустая она бывает и посреди работы. */
	private static final int CALM = 10, MOST = 1200;

	private Drawn() {
	}

	static boolean now(Minecraft client) {
		return client.levelRenderer.hasRenderedAllSections();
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
