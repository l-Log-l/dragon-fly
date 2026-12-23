package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.content.Contents;
import dev.dragonfly.content.Corners;
import dev.dragonfly.gametest.mixin.ServerGamePacketListenerImplAccessor;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Киянка в руке игрока: он видит, что поедет, спускает корабль, летит на нём и сажает — а картинка при этом ни разу не мигает. */
public class DockClientTest implements FabricClientGameTest {
	private ClientGameTestContext context;
	private TestServerContext server;

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("dock")) {
			return;
		}
		this.context = context;
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			server = game.getServer();
			server.runCommand("gamerule minecraft:advance_time false");
			server.runCommand("time set 6000");
			server.runCommand("weather clear");
			server.runCommand("gamemode survival @a");
			server.runCommand("fill 0 -60 0 6 -60 8 oak_planks");
			server.runCommand("fill 0 -59 0 6 -59 8 oak_fence");
			server.runCommand("fill 1 -59 1 5 -59 7 air");
			server.runCommand("fill 3 -59 1 3 -55 1 stripped_oak_log");
			server.runCommand("fill 1 -58 2 5 -56 2 white_wool");
			server.runCommand("fill 1 -58 1 5 -58 1 oak_stairs[facing=south]");
			server.runCommand("setblock 5 -59 3 chest[facing=west]");
			server.runCommand("setblock 1 -59 3 dragonfly:keel");
			server.runCommand("setblock 4 -59 7 lantern");
			server.runCommand("give @a dragonfly:mallet");
			server.runCommand("give @a dragonfly:keel");
			server.runCommand("tp @a 3.5 -60 12.5 180 0");
			context.waitTicks(20);
			game.getClientWorld().waitForChunksRender();
			context.takeScreenshot("dock-0-goes");
			context.runOnClient(client -> client.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
			context.takeScreenshot("dock-0-hand");
			context.runOnClient(client -> client.options.setCameraType(CameraType.FIRST_PERSON));
			check(context.computeOnClient(client -> client.player.getMainHandItem().is(Contents.MALLET)), "киянки в руке нет");

			// углы: крадучись, два удара
			look(new Vec3(0.5, -59.5, 9));
			server.runCommand("tp @a 1.5 -60 11.5");
			context.waitTicks(5);
			look(new Vec3(0.5, -59.5, 9));
			context.waitTicks(3);
			context.getInput().holdKey(options -> options.keyShift);
			context.waitTicks(3);
			context.getInput().pressKey(options -> options.keyUse);
			context.waitTicks(3);
			look(new Vec3(3.5, -59.5, 9));
			context.waitTicks(5);
			context.takeScreenshot("dock-1-box");
			check(context.computeOnClient(client -> Corners.of(client.player.getMainHandItem(), client.level) != null), "угол не отмечен");
			look(new Vec3(3.5, -40, 9));
			context.waitTicks(2);
			context.getInput().pressKey(options -> options.keyUse);
			context.waitTicks(3);
			check(context.computeOnClient(client -> Corners.of(client.player.getMainHandItem(), client.level) == null), "крадучись в воздух, а угол не забыт");
			context.getInput().releaseKey(options -> options.keyShift);

			// спуск
			server.runCommand("tp @a 3.5 -59 6.5 180 45");
			context.waitTicks(10);
			context.getInput().pressKey(options -> options.keyUse);
			context.waitFor(client -> !ClientConstructs.of(client.level).isEmpty());
			int teleports = teleports();
			Deck deck = new Deck(context, server);
			for (int t = 0; t < 40; t++) {
				// меньше 45°: иначе она довернётся на четверть, а рисунок досок всегда смотрит по сторонам света
				deck.sail(new Vec3(1, 1.5, 0), new Vec3(0, 0.3, 0));
			}
			for (int t = 0; t < 10; t++) {
				deck.sail(Vec3.ZERO, Vec3.ZERO);
			}
			context.takeScreenshot("dock-2-place");

			// посадка
			context.getInput().pressKey(options -> options.keyUse);
			context.waitTick();
			check(server.computeOnServer(minecraft -> ServerConstructs.of(minecraft.overworld()).landing(Deck.of(minecraft.overworld()))), "киянка не сажает");
			Path last = null;
			double worst = 0;
			int after = 0;
			for (int t = 0; after < 8; t++) {
				check(t < 60, "не села");
				Path now = context.takeScreenshot("dock-3-land-%02d".formatted(t));
				boolean landed = context.computeOnClient(client -> ClientConstructs.of(client.level).isEmpty());
				if (landed && last != null) {
					double changed = changed(last, now);
					worst = Math.max(worst, changed);
					check(changed < 0.04, "через %d тиков после посадки сменилось %.1f%% картинки", after, changed * 100);
				}
				after += landed ? 1 : 0;
				last = now;
			}
			check(teleports() == teleports, "сервер переставлял игрока: %d раз", teleports() - teleports);
			double[] feet = context.computeOnClient(client -> new double[] {client.player.getY(), client.player.onGround() ? 1 : 0});
			check(feet[1] == 1 && Math.abs(feet[0] - Math.rint(feet[0])) < 0.002, "игрок стоит на высоте %.4f", feet[0]);
			BlockPos under = context.computeOnClient(client -> client.player.getOnPos());
			check(context.computeOnClient(client -> client.level.getBlockState(under).is(Blocks.OAK_PLANKS)), "под игроком нет палубы");
			check(server.computeOnServer(minecraft -> minecraft.overworld().getBlockState(under).is(Blocks.OAK_PLANKS)), "на сервере под игроком нет палубы");
			context.waitTicks(60);
			check(context.computeOnClient(client -> ClientConstructs.of(client.level).ghosts().isEmpty()), "прежняя картинка осталась");
			context.takeScreenshot("dock-4-landed");
			System.out.printf("ПРИЧАЛ: после посадки сменилось не больше %.2f%% картинки%n", worst * 100);
		}
	}

	private void look(Vec3 at) {
		context.runOnClient(client -> client.player.lookAt(EntityAnchorArgument.Anchor.EYES, at));
	}

	private int teleports() {
		return server.computeOnServer(minecraft -> ((ServerGamePacketListenerImplAccessor) minecraft.getPlayerList().getPlayers().getFirst().connection).dragonfly$teleports());
	}

	/** Доля заметно сменившихся точек. Низ с рукой и панелью не в счёт. */
	private static double changed(Path before, Path after) {
		try {
			BufferedImage a = ImageIO.read(before.toFile()), b = ImageIO.read(after.toFile());
			int height = a.getHeight() * 3 / 4, count = 0;
			for (int x = 0; x < a.getWidth(); x++) {
				for (int y = 0; y < height; y++) {
					int one = a.getRGB(x, y), other = b.getRGB(x, y);
					int far = Math.max(Math.abs((one >> 16 & 255) - (other >> 16 & 255)), Math.max(Math.abs((one >> 8 & 255) - (other >> 8 & 255)), Math.abs((one & 255) - (other & 255))));
					count += far > 40 ? 1 : 0;
				}
			}
			return (double) count / (a.getWidth() * height);
		} catch (IOException problem) {
			throw new UncheckedIOException(problem);
		}
	}
}
