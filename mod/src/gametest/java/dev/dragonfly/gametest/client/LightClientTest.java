package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.gametest.Shipyard;
import java.nio.file.Path;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.world.phys.Vec3;

/** Свет: те же блоки, ставшие кораблём, выглядят так же, как стояли в мире, — и в тёмной пещере, и при своих лампах. */
public class LightClientTest implements FabricClientGameTest {
	private ClientGameTestContext context;
	private TestServerContext server;
	private Deck deck;

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("light")) {
			return;
		}
		this.context = context;
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			server = game.getServer();
			deck = new Deck(context, server);
			run("gamerule minecraft:advance_time false", "gamerule minecraft:random_tick_speed 0", "time set 6000", "weather clear", "gamemode spectator @a");
			context.runOnClient(client -> client.options.hideGui = true);

			// пещера: комната без неба
			run("fill -13 -60 -13 13 -40 13 stone hollow", "tp @a 8.5 -49 8.5 135 20");
			run("setblock -12 -50 -3 wall_torch[facing=east]");
			stage("cave");
			run("setblock -12 -50 -3 air");
			stage("dark");
			stage("lantern", "setblock 0 -53 0 lantern", "setblock 3 -54 1 glowstone");

			// под небом: тень и лампы ночью
			run("fill -13 -60 -13 13 -40 13 air", "fill -9 -60 -9 -9 -46 9 white_concrete", "tp @a 11.5 -50 11.5 135 15");
			// дальние чанки приходят позже и сдвигают горизонт
			game.getClientWorld().waitForChunksRender();
			stage("day");
			run("time set 18000");
			stage("night", "setblock 0 -53 0 lantern", "setblock -3 -54 1 glowstone");
		}
	}

	private void run(String... commands) {
		for (String command : commands) {
			server.runCommand(command);
		}
	}

	private Path shot(String name) {
		return context.takeScreenshot("light-" + name);
	}

	/** Строит корабль, снимает его как постройку, спускает и снимает снова. */
	private void stage(String name, String... more) {
		run("fill -3 -54 -3 3 -54 3 oak_planks", "fill -3 -53 -3 3 -52 -3 white_concrete", "fill -3 -51 -3 3 -51 0 stone_slab[type=top]",
				"fill -3 -53 -2 -3 -52 0 light_blue_wool", "fill 3 -53 -2 3 -52 0 glass", "setblock 2 -53 2 oak_stairs[facing=west]", "setblock 1 -53 3 potted_poppy", "setblock -2 -53 2 chest[facing=south]",
				"setblock -1 -53 -2 redstone_torch", "summon armor_stand 1.5 -53 -0.5 {NoGravity:1b}", "setblock -2 -53 0 oak_wall_sign[facing=east]{front_text:{messages:['Свет','','','']}}");
		run(more);
		context.waitTicks(20);
		context.waitFor(client -> client.levelRenderer.hasRenderedAllSections());
		context.waitTicks(5);
		Path world = shot(name + "-0-world");
		deck.launch(-3, -54, -3);
		deck.steer(Vec3.ZERO, Vec3.ZERO, 15);
		Path ship = shot(name + "-1-ship");
		double little = Frames.changed(world, ship, 8, 6), much = Frames.changed(world, ship, 8, 20);
		System.out.printf("СВЕТ %s: сменилось %.2f%% картинки больше чем на 6 из 255, %.2f%% — больше чем на 20%n", name, little * 100, much * 100);
		deck.steer(Vec3.ZERO, new Vec3(0, 1.5, 0), 12);
		deck.steer(Vec3.ZERO, Vec3.ZERO, 3);
		shot(name + "-2-turned");
		deck.steer(Vec3.ZERO, new Vec3(3, 0, 0), 18);
		deck.steer(Vec3.ZERO, Vec3.ZERO, 6);
		shot(name + "-3-rolled");
		check(little < 0.04 && much < 0.002, "%s: корабль выглядит не так, как те же блоки в мире", name);
		server.runCommand("kill @e[type=!player]");
		server.runOnServer(minecraft -> List.copyOf(ServerConstructs.of(minecraft.overworld()).all()).forEach(Shipyard::scrap));
		context.waitFor(client -> ClientConstructs.of(client.level).isEmpty());
		context.waitTicks(5);
		check(context.computeOnClient(client -> ClientConstructs.of(client.level).isEmpty()), "корабль не убран");
	}
}
