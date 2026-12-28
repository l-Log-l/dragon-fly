package dev.dragonfly.gametest.client;

import dev.dragonfly.Tuning;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.construct.Assembly;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.settings.Clerk;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/** Самое тяжёлое, что игрок может устроить: вырвать из земли холм с лесом, подбросить и дать ему упасть. */
public class CrashClientTest implements FabricClientGameTest {
	/** Половина стороны холма и как глубоко он уходит в землю, блоков. */
	private static final int HALF = Integer.getInteger("dragonfly.crash.half", 24), DEEP = 10;
	/** Тик длиннее этого — игра уже кажется зависшей, мс. */
	private static final double STUCK = 3000;
	/** А после такого стоит узнать, на что он ушёл. */
	private static final double SLOW = 250;
	/** За столько тиков холм взлетит, упадёт и остановится. Крушение идёт замедленно, а рядом могут идти ещё две сцены. */
	private static final int MOST = 1200;

	@Override
	public void runTest(ClientGameTestContext context) {
		if (Chosen.has("crash")) {
			run(context, "crash", 100, 0);
		}
		if (Chosen.has("fling")) {
			run(context, "fling", 1000, 10);
		}
	}

	/** @param turn через сколько тиков толкнуть обратно вниз с той же силой; 0 — пусть падает сам */
	private static void run(ClientGameTestContext context, String name, double speed, int turn) {
		// лес на холмах у самого места появления
		try (TestSingleplayerContext game = context.worldBuilder().setUseConsistentSettings(false).adjustSettings(ui -> {
			ui.setSeed("-6939427467333284381");
			ui.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
			ui.setAllowCommands(true);
		}).create(); Hush ignored = new Hush(context, game.getServer()); Sampler sampler = new Sampler()) {
			TestServerContext server = game.getServer();
			server.runCommand("time set 6000");
			server.runCommand("gamemode spectator @a");
			double worst = fall(context, game, sampler, name, new BlockPos(20, 0, -171), speed, turn);
			if (worst > STUCK) {
				throw new AssertionError("худший тик — %.0f мс".formatted(worst));
			}
		}
	}

	/** @return самый долгий тик, мс */
	private static double fall(ClientGameTestContext context, TestSingleplayerContext game, Sampler sampler, String name, BlockPos place, double speed, int turn) {
		TestServerContext server = game.getServer();
		server.runCommand("tp @a %d 150 %d 180 35".formatted(place.getX(), place.getZ() + HALF + 45));
		context.waitTicks(40);
		game.getClientWorld().waitForChunksRender();
		sampler.part(name + " сборка");
		ServerConstruct hill = server.computeOnServer(minecraft -> assemble(minecraft.overworld(), place));
		context.waitTicks(10);
		context.takeScreenshot(name + "-start");
		sampler.part(name + " полёт");
		// если что-то пойдёт не так, последние секунды уже записаны
		server.runCommand("dragonengine record");
		push(server, hill, speed);
		boolean falls = false;
		double worst = 0;
		int left = 40;
		for (int tick = 1; left > 0; tick++) {
			if (tick > MOST) {
				throw new AssertionError("за %d тиков холм так и не остановился".formatted(MOST));
			}
			long start = System.nanoTime();
			context.waitTick();
			double time = (System.nanoTime() - start) / 1e6;
			worst = Math.max(worst, time);
			sampler.tick(time > SLOW);
			if (tick == turn) {
				push(server, hill, -speed);
			}
			State now = server.computeOnServer(minecraft -> state(hill));
			if (time > 100 || tick % 40 == 0) {
				System.out.printf(Locale.ROOT, "ПАДЕНИЕ %s, тик %d: %.0f мс; %s%n", name, tick, time, now);
			}
			if (!falls && now.speed < -5 && now.low < now.ground + 60 + Math.abs(now.speed) / 10) {
				falls = true;
				sampler.part(name + " удар");
				context.takeScreenshot(name + "-falls");
			}
			// ещё две секунды после того, как лёг или рассыпался
			if (falls && Math.abs(now.speed) < 2) {
				left--;
			}
		}
		context.takeScreenshot(name + "-end");
		server.runCommand("dragonengine record");
		return worst;
	}

	private static ServerConstruct assemble(ServerLevel level, BlockPos place) {
		BlockPos middle = level.getHeightmapPos(Heightmap.Types.OCEAN_FLOOR, place);
		long start = System.nanoTime();
		Clerk.set(level.getServer(), Tuning.MOST_BLOCKS, 1 << 20);
		try {
			LongOpenHashSet blocks = Assembly.box(level, middle.offset(-HALF, -DEEP, -HALF), middle.offset(HALF - 1, 40, HALF - 1));
			long chosen = System.nanoTime();
			ServerConstruct hill = Assembly.assemble(level, blocks);
			System.out.printf(Locale.ROOT, "ПАДЕНИЕ собрано %d блоков: выбор %.0f мс, сборка %.0f мс%n", blocks.size(), (chosen - start) / 1e6, (System.nanoTime() - chosen) / 1e6);
			return hill;
		} catch (AssemblyException refused) {
			throw new AssertionError(refused.reason().getString(), refused);
		}
	}

	private static void push(TestServerContext server, ServerConstruct hill, double speed) {
		server.runOnServer(minecraft -> ServerConstructs.of(hill.level()).launch(hill, new Vec3(0, speed, 0), Vec3.ZERO));
	}

	private record State(double speed, double low, int ground, int constructs, int items, double server) {
		@Override
		public String toString() {
			return String.format(Locale.ROOT, "скорость %.0f, низ %.0f, конструкций %d, вещей %d, тик сервера %.0f мс", speed, low, constructs, items, server);
		}
	}

	private static State state(ServerConstruct hill) {
		ServerLevel level = hill.level();
		ServerConstructs constructs = ServerConstructs.of(level);
		boolean whole = constructs.get(hill.id) == hill;
		BlockPos middle = BlockPos.containing(hill.bounds().getCenter());
		return new State(whole ? hill.velocity().y : 0, hill.bounds().minY, level.getHeight(Heightmap.Types.MOTION_BLOCKING, middle.getX(), middle.getZ()), constructs.all().size(),
				level.getEntities(EntityType.ITEM, item -> true).size(), level.getServer().getAverageTickTimeNanos() / 1e6);
	}
}
