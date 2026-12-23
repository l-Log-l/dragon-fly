package dev.dragonfly.gametest.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.gametest.Fit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.world.phys.Vec3;

/** Конструкция в кадре: собранная выглядит так же, как те же блоки в мире, повёрнутая — повёрнутой. */
public class ShowTest implements FabricClientGameTest {
	/** Кораблик: дерево, стекло, свет, сундук, табличка, трава. */
	private static final String[] SHIP = {
			"fill 0 -50 0 9 -50 4 oak_planks",
			"fill 0 -49 0 9 -49 4 oak_planks hollow",
			"fill 1 -49 1 8 -49 3 air",
			"fill 0 -48 0 9 -48 0 oak_fence",
			"fill 0 -48 4 9 -48 4 oak_fence",
			"fill 1 -49 1 3 -46 3 spruce_planks hollow",
			"fill 1 -48 2 1 -47 2 glass",
			"fill 2 -48 1 2 -47 1 light_blue_stained_glass",
			"fill 2 -48 3 2 -47 3 light_blue_stained_glass",
			"setblock 3 -48 2 air",
			"setblock 2 -47 2 lantern[hanging=true]",
			"setblock 5 -49 2 chest[facing=south]",
			"setblock 6 -49 2 furnace[facing=south]",
			"setblock 7 -49 2 grass_block",
			"setblock 7 -48 2 poppy",
			"setblock 8 -49 2 oak_stairs[facing=west]",
			"setblock 5 -49 3 oak_sign[rotation=0]{front_text:{messages:['Dragon','Fly','','']}}",
			"setblock 9 -48 2 torch",
			"setblock 4 -49 3 red_bed[facing=west,part=head]",
			"setblock 5 -45 2 white_wool",
	};

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("show")) {
			return;
		}
		context.runOnClient(client -> {
			List<String> missing = Fit.missing("dragonfly.client.mixins.json");
			Deck.check(missing.isEmpty(), "не встали на место: %s", missing);
		});
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			TestServerContext server = game.getServer();
			server.runCommand("gamerule minecraft:advance_time false");
			server.runCommand("time set 6000");
			server.runCommand("weather clear");
			for (String command : SHIP) {
				server.runCommand(command);
			}
			server.runCommand("gamemode spectator @a");
			look(server, 4.5, -44, 11.5, 180, 28);
			context.runOnClient(client -> client.options.hideGui = true);
			context.waitTicks(20);
			game.getClientWorld().waitForChunksRender();
			context.waitTicks(20);
			Path before = context.takeScreenshot("world-blocks");

			// время стоит: конструкция появляется, но не падает
			server.runCommand("tick freeze");
			server.runCommand("construct assemble 0 -50 0 9 -45 4");
			context.waitFor(client -> !ClientConstructs.of(client.level).isEmpty());
			context.waitTicks(20);
			Path after = context.takeScreenshot("construct");
			compare(before, after);

			server.runCommand("tick unfreeze");
			launch(server, new Vec3(0, 9, 0), new Vec3(0.5, 1.2, 0.3));
			for (int i = 1; i <= 4; i++) {
				context.waitTicks(8);
				context.takeScreenshot("flight-" + i);
			}
			context.waitTicks(100);
			context.takeScreenshot("landed");
			look(server, -4, -57, 9, -145, 10);
			context.waitTicks(5);
			context.takeScreenshot("landed-close");
		}
	}

	private static void look(TestServerContext server, double x, double y, double z, double yaw, double pitch) {
		server.runCommand("tp @a %s %s %s %s %s".formatted(x, y, z, yaw, pitch));
	}

	private static void launch(TestServerContext server, Vec3 velocity, Vec3 spin) {
		server.runOnServer(minecraft -> {
			ServerConstructs constructs = ServerConstructs.of(minecraft.overworld());
			for (ServerConstruct construct : constructs.all()) {
				constructs.launch(construct, velocity, spin);
			}
		});
	}

	/** Насколько отличаются два кадра: средняя разница и доля точек, которые сменились заметно. */
	private static void compare(Path before, Path after) {
		try (NativeImage a = NativeImage.read(Files.newInputStream(before)); NativeImage b = NativeImage.read(Files.newInputStream(after))) {
			long total = 0, changed = 0, points = (long) a.getWidth() * a.getHeight();
			for (int y = 0; y < a.getHeight(); y++) {
				for (int x = 0; x < a.getWidth(); x++) {
					int p = a.getPixel(x, y), q = b.getPixel(x, y), most = 0;
					for (int shift = 0; shift < 24; shift += 8) {
						int d = Math.abs((p >> shift & 255) - (q >> shift & 255));
						total += d;
						most = Math.max(most, d);
					}
					changed += most > 24 ? 1 : 0;
				}
			}
			System.out.printf("КАДРЫ: средняя разница %.3f из 255, заметно сменилось %.2f%% точек%n", total / (3.0 * points), 100.0 * changed / points);
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}
}
