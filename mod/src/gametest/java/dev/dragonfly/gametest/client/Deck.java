package dev.dragonfly.gametest.client;

import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/** Палуба в проверке с окном: ведёт её сервер, а смотрят на неё глазами игрока. */
record Deck(ClientGameTestContext context, TestServerContext server) {
	/** Столько тяготение отнимает у скорости за тик. */
	private static final double LIFT = 9.81 * 0.05 * 0.5;

	static ServerConstruct of(ServerLevel level) {
		return ServerConstructs.of(level).all().iterator().next();
	}

	static ClientConstruct of(Minecraft client) {
		return ClientConstructs.of(client.level).all().iterator().next();
	}

	/** Задаёт скорости и ждёт тик: если звать каждый тик, палуба движется ровно и не падает. */
	void steer(Vec3 velocity, Vec3 spin) {
		server.runOnServer(minecraft -> ServerConstructs.of(minecraft.overworld()).launch(of(minecraft.overworld()), velocity.add(0, LIFT, 0), spin));
		context.waitTick();
	}

	void steer(Vec3 velocity, Vec3 spin, int ticks) {
		for (int i = 0; i < ticks; i++) {
			steer(velocity, spin);
		}
	}

	static void check(boolean good, String what, Object... parts) {
		if (!good) {
			throw new AssertionError(what.formatted(parts));
		}
	}
}
