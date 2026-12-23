package dev.dragonfly.gametest.client;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;

/**
 * Перед выходом из мира всё в нём замирает: стенд считает пакеты, и посланный в миг выхода сбивает ему счёт. Конструкции остаются там,
 * где были, со всей своей скоростью.
 */
record Hush(ClientGameTestContext context, TestServerContext server) implements AutoCloseable {
	@Override
	public void close() {
		server.runCommand("tick freeze");
		context.waitTicks(3);
	}
}
