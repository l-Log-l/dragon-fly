package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.content.Contents;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.DeltaTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.opengl.GL11;

/** Волна по кораблю, который собирают и сажают: она никуда его не сдвигает, ничего не оставляет после себя и почти ничего не стоит. */
public class WaveClientTest implements FabricClientGameTest {
	private ClientGameTestContext context;
	private Boat boat;

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("wave")) {
			return;
		}
		this.context = context;
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			TestServerContext server = game.getServer();
			boat = new Boat(context, server);
			boat.run("gamerule minecraft:advance_time false", "time set 6000", "weather clear", "gamemode spectator @a");
			context.runOnClient(client -> client.options.hideGui = true);
			boat.build();
			boat.run("tp @a -4.5 -52.5 10.5 -135 18");
			context.waitTicks(20);
			game.getClientWorld().waitForChunksRender();
			Path built = context.takeScreenshot("wave-0-built");

			boat.press();
			Boat.still(built, boat.film("up", 30, 3));
			Vec3 place = place();
			context.waitTicks(20);
			Path afloat = context.takeScreenshot("wave-1-afloat");
			double last = Frames.changed(built, afloat);
			check(last < 0.05, "волна прошла, а сменилось %.1f%% картинки", last * 100);
			check(place().distanceTo(place) < 0.05, "после волны корабль сдвинулся на %.3f", place().distanceTo(place));
			boat.press();
			List<Film.Shot> down = boat.film("down", 26, 3);
			check(boat.wave() == -1, "не сел");
			Boat.same(built, down.stream().filter(shot -> shot.time() < 0).toList());
			double landed = Frames.changed(built, context.takeScreenshot("wave-2-landed"));
			check(landed < 0.02, "после посадки сменилось %.1f%% картинки", landed * 100);
			System.out.printf("ВОЛНА: после неё сменилось %.2f%% картинки, после посадки — %.2f%%%n", last * 100, landed * 100);

			// ночью, с палубы
			boat.run("time set 18000", "tp @a 10.5 -56 2.5 90 18");
			context.waitTicks(15);
			Path dark = context.takeScreenshot("wave-3-night");
			boat.press();
			Boat.still(dark, boat.film("night", 28, 3));
			boat.run("tp @a -4.5 -52.5 10.5 -135 18");

			// киль без клея: в швах мёда нет, кромки медные. Ночь здесь для ламп: земля вокруг них не должна мигнуть
			server.runOnServer(minecraft -> List.copyOf(ServerConstructs.of(minecraft.overworld()).all()).forEach(ship -> ServerConstructs.of(minecraft.overworld()).discard(ship)));
			context.waitFor(client -> ClientConstructs.of(client.level).isEmpty());
			boat.cabin();
			boat.run("setblock 2 -59 5 wall_torch[facing=south]", "setblock 4 -59 5 wall_torch[facing=south]", "setblock -1 -59 2 wall_torch[facing=west]", "setblock 6 -60 5 lantern");
			context.waitTicks(20);
			Path cabin = context.takeScreenshot("wave-4-cabin");
			boat.press(Contents.KEEL, new BlockPos(3, -59, 2));
			Boat.still(cabin, boat.film("plain", 28, 3));
			boat.run("time set 6000");
			big(server);
		}
	}

	private Vec3 place() {
		return context.computeOnClient(client -> Deck.of(client).frame().out(0, 0, 0));
	}

	/** Корабль в тридцать тысяч блоков: сколько стоит кадр без волны и с ней. */
	private void big(TestServerContext server) {
		server.runOnServer(minecraft -> List.copyOf(ServerConstructs.of(minecraft.overworld()).all()).forEach(ship -> ServerConstructs.of(minecraft.overworld()).discard(ship)));
		context.waitFor(client -> ClientConstructs.of(client.level).isEmpty());
		boat.run("tp @a -14 -34 48 -125 22", "fill 0 -60 0 79 -45 23 spruce_planks hollow");
		for (int deck = -56; deck < -46; deck += 4) {
			boat.run("fill 1 %d 1 78 %d 22 oak_planks".formatted(deck, deck), "fill 8 %d 1 8 %d 22 birch_planks".formatted(deck + 1, deck + 3), "fill 40 %d 1 40 %d 22 birch_planks".formatted(deck + 1, deck + 3));
		}
		boat.run("fill 0 -44 0 79 -44 23 oak_fence", "fill 1 -44 1 78 -44 22 air", "fill 40 -44 10 41 -20 11 stripped_spruce_log", "fill 41 -40 0 41 -22 23 white_wool", "setblock 4 -55 4 dragonfly:keel");
		context.waitTicks(20);
		context.waitFor(client -> client.levelRenderer.hasRenderedAllSections());
		Path built = context.takeScreenshot("wave-5-big");
		double before = frame();
		boat.press(Contents.KEEL, new BlockPos(4, -55, 4));
		Film film = new Film(context, "big", Boat::wave);
		int waited = 0;
		while (boat.wave() <= 0) {
			film.tick(3);
			check(++waited < 40, "волна не трогается");
		}
		double most = 0, sum = 0;
		int ticks = 0;
		for (; boat.wave() > 0; ticks++) {
			double one = frame();
			most = Math.max(most, one);
			sum += one;
			film.tick(1);
		}
		Boat.still(built, film.develop());
		context.waitTicks(10);
		System.out.printf(Locale.ROOT, "ВОЛНА: корабль в %d блоков, со щелчка до волны %d тиков, шла %d; кадр: в мире %.2f мс, с волной %.2f (худший %.2f), после %.2f%n",
				server.computeOnServer(minecraft -> Deck.of(minecraft.overworld()).cells().size()), waited, ticks, before, sum / ticks, most, frame());
	}

	/** Сколько миллисекунд рисуется кадр — вместе с видеокартой. */
	private double frame() {
		return context.computeOnClient(client -> {
			int count = 10;
			GL11.glFinish();
			long start = System.nanoTime();
			for (int i = 0; i < count; i++) {
				client.gameRenderer.render(DeltaTracker.ONE, true);
				GL11.glFinish();
			}
			return (System.nanoTime() - start) / 1e6 / count;
		});
	}
}
