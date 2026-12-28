package dev.dragonfly.gametest.client;

import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.construct.Assembly;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Figure;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** Палуба в проверке с окном: ведёт её сервер, а смотрят на неё глазами игрока. */
record Deck(ClientGameTestContext context, TestServerContext server) {
	/** Столько тяготение отнимает у скорости за тик. */
	private static final double LIFT = 9.81 * 0.05 * 0.5;
	/** Плавный ход: на столько за тик меняются скорость, блоков/с, и вращение, радиан/с. Стоящий на палубе этого не замечает. */
	private static final double EASE = 1, TURN = 0.1;

	static ServerConstruct of(ServerLevel level) {
		return ServerConstructs.of(level).all().iterator().next();
	}

	static ClientConstruct of(Minecraft client) {
		return ClientConstructs.of(client.level).all().iterator().next();
	}

	/** Спускает постройку, в которой есть этот блок, и держит её на месте, пока её не увидит игрок: ни на волос не опустилась. */
	void launch(int x, int y, int z) {
		server.runOnServer(minecraft -> {
			try {
				Assembly.launch(minecraft.overworld(), new BlockPos(x, y, z), null);
			} catch (AssemblyException refused) {
				throw new AssertionError(refused.reason().getString());
			}
		});
		do {
			steer(Vec3.ZERO, Vec3.ZERO);
		} while (context.computeOnClient(client -> ClientConstructs.of(client.level).isEmpty()));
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

	/** Держит её на месте, пока картинка не догонит игру: на занятой машине свет и сетки готовы не сразу. */
	void settle() {
		int left = 400, calm = 0;
		do {
			steer(Vec3.ZERO, Vec3.ZERO, 2);
			calm = context.computeOnClient(client -> of(client).light.fresh() && of(client).model.fresh() && Drawn.now(client)) ? calm + 1 : 0;
		} while (left-- > 0 && calm < 5);
		check(left > 0, "картинка так и не готова");
	}

	/** То же, но к этим скоростям палуба идёт плавно: рывок сбил бы стоящих с ног. */
	void sail(Vec3 velocity, Vec3 spin) {
		server.runOnServer(minecraft -> sail(of(minecraft.overworld()), velocity, spin));
		context.waitTick();
	}

	static void sail(ServerConstruct construct, Vec3 velocity, Vec3 spin) {
		ServerConstructs.of(construct.level()).launch(construct, toward(construct.velocity().add(0, LIFT, 0), velocity, EASE).add(0, LIFT, 0), toward(construct.spin(), spin, TURN));
	}

	private static Vec3 toward(Vec3 from, Vec3 to, double most) {
		Vec3 change = to.subtract(from);
		return change.length() <= most ? to : from.add(change.scale(most / change.length()));
	}

	/** Место подошвы на палубе: существо держится за неё серединой нижнего куба, а рисуется отвесно. */
	static Vec3 sole(Frame frame, Entity entity, Vec3 feet) {
		double core = Figure.core(entity);
		return frame.in(feet.x, feet.y + core, feet.z).subtract(0, core, 0);
	}

	static Vec3 sole(Construct construct, Entity entity) {
		return sole(construct.frame(), entity, entity.position());
	}

	/** То же в кадре {@code part}. */
	static Vec3 sole(Construct construct, Entity entity, float part) {
		return sole(construct.frame(), entity, feet(entity, part));
	}

	static Vec3 feet(Entity entity, float part) {
		return new Vec3(Mth.lerp(part, entity.xo, entity.getX()), Mth.lerp(part, entity.yo, entity.getY()), Mth.lerp(part, entity.zo, entity.getZ()));
	}

	static void check(boolean good, String what, Object... parts) {
		if (!good) {
			throw new AssertionError(what.formatted(parts));
		}
	}
}
