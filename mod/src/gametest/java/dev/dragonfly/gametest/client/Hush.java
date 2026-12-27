package dev.dragonfly.gametest.client;

import dev.dragonfly.client.iris.ShaderPack;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;

/**
 * Перед выходом из мира всё в нём замирает: стенд считает пакеты, и посланный в миг выхода сбивает ему счёт. Конструкции остаются там,
 * где были, со всей своей скоростью.
 */
record Hush(ClientGameTestContext context, TestServerContext server) implements AutoCloseable {
	Hush {
		Faithful.watch();
	}

	@Override
	public void close() {
		Deck.check(context.computeOnClient(client -> ShaderPack.on()) != Chosen.PACK.isEmpty(), "шейдер-пак «%s» не тот или не включился", Chosen.PACK);
		server.runCommand("tick freeze");
		context.waitTicks(3);
		Faithful.rest(context, server);
	}
}
