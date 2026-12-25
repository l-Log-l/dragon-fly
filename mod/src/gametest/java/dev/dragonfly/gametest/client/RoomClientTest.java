package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.construct.ServerConstruct;
import java.nio.file.Path;
import java.util.Locale;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * Что из мира видно внутри конструкции, когда вокруг лава и вода: сквозь пол дома трава не прорастает, а без пола он стоит на настоящей
 * земле, и трава на ней настоящая. Разбился дом в воздухе — комнаты у обломков больше нет.
 */
public class RoomClientTest implements FabricClientGameTest {
	private static final double EYES = 1.62;
	/** На столько блоков вбок дом переезжает, прежде чем в него заглядывают. */
	private static final int AWAY = 9;

	private ClientGameTestContext context;
	private TestServerContext server;
	private Deck deck;

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("room")) {
			return;
		}
		this.context = context;
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			server = game.getServer();
			deck = new Deck(context, server);
			run("gamerule minecraft:advance_time false", "time set 6000", "weather clear", "gamemode spectator @a");
			context.runOnClient(client -> client.options.hideGui = true);
			// каменная земля, под ней лава, рядом с домом и там, куда он едет, — вода; трава в два блока высотой
			run("fill -12 -61 -12 24 -61 12 stone", "setblock 1 -62 -2 lava", "setblock 10 -62 -2 lava", "setblock 4 -61 0 water", "setblock 13 -61 0 water",
					"setblock 10 -61 1 grass_block", "setblock 10 -60 1 tall_grass[half=lower]", "setblock 10 -59 1 tall_grass[half=upper]",
					"fill -3 -60 -3 3 -56 3 oak_planks", "fill -2 -59 -2 2 -57 2 air", "setblock 0 -56 0 glowstone", "tp @a -1.6 -58 -1.6 -45 50");
			context.waitTicks(20);
			context.waitFor(client -> client.levelRenderer.hasRenderedAllSections());
			deck.launch(-3, -60, -3);
			context.waitFor(client -> !ClientConstructs.of(client.level).isEmpty() && Deck.of(client).rooms().count() == 1);
			deck.steer(new Vec3(6, 0, 0), Vec3.ZERO, AWAY * 20 / 6);
			hold(15);
			check(server.computeOnServer(minecraft -> minecraft.overworld().getBlockState(new BlockPos(10, -59, 1)).is(Blocks.TALL_GRASS)), "траву примяло");

			look(-1.6, 2.9, -1.6, -45, 50);
			double through = Frames.green(shot("0-floor"), 0, 0, 1, 1);

			remove(at -> at.getY() == 0 && Math.max(Math.abs(at.getX() - 3), Math.abs(at.getZ() - 3)) < 3);
			hold(15);
			look(-1.6, 2.9, -1.6, -45, 50);
			Path open = shot("1-no-floor");
			double grown = Frames.green(open, 0, 0, 1, 1), holes = sky(open);

			// над сухим местом от дома остались столб и две балки
			deck.steer(new Vec3(0, 6, 0), Vec3.ZERO, 40);
			hold(5);
			remove(at -> !(at.getX() == 0 && at.getZ() == 0 || at.getY() == 4 && (at.getZ() == 0 || at.getX() == 6)));
			hold(5);
			int rooms = context.computeOnClient(client -> Deck.of(client).rooms().cells().size());
			deck.steer(new Vec3(0, -6, 0), Vec3.ZERO, 40);
			hold(5);
			look(0, 9, 4.5, 180, 65);
			double wreck = sky(shot("2-wreck"));
			System.out.printf(Locale.ROOT, "КОМНАТА: травы сквозь пол %.2f%%, без пола %.2f%%; дыр в земле %.1f%% и %.1f%%; секций комнаты у обломков %d%n", through * 100, grown * 100,
					holes * 100, wreck * 100, rooms);
			check(through < 0.0005, "сквозь пол видно траву: %.2f%%", through * 100);
			check(grown > 0.01, "в доме без пола травы не видно: %.2f%%", grown * 100);
			check(holes < 0.002, "в доме без пола земля дырявая: %.1f%%", holes * 100);
			check(rooms == 0, "дома больше нет, а комната осталась");
			check(wreck < 0.002, "под обломками земля дырявая: %.1f%%", wreck * 100);
		}
	}

	private void run(String... commands) {
		for (String command : commands) {
			server.runCommand(command);
		}
	}

	private void hold(int ticks) {
		deck.steer(Vec3.ZERO, Vec3.ZERO, ticks);
	}

	private Path shot(String name) {
		return context.takeScreenshot("room-" + name);
	}

	/** Убирает блоки дома; места — от его нижнего угла. */
	private void remove(Predicate<BlockPos> which) {
		server.runOnServer(minecraft -> {
			ServerLevel level = minecraft.overworld();
			ServerConstruct house = Deck.of(level);
			BlockPos corner = house.zero.offset(BlockPos.containing(house.box().getMinPosition()));
			for (BlockPos at : BlockPos.betweenClosed(0, 0, 0, 6, 4, 6)) {
				if (which.test(at)) {
					level.setBlock(corner.offset(at), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
				}
			}
		});
	}

	/** Ставит глаза в это место, считая от середины низа дома. */
	private void look(double x, double y, double z, float yaw, float pitch) {
		Vec3 eyes = server.computeOnServer(minecraft -> {
			ServerConstruct house = Deck.of(minecraft.overworld());
			Vec3 low = house.box().getMinPosition();
			return house.frame().out(low.x + 3.5, low.y, low.z + 3.5).add(x, y, z);
		});
		server.runCommand(String.format(Locale.ROOT, "tp @a %.3f %.3f %.3f %.1f %.1f", eyes.x, eyes.y - EYES, eyes.z, yaw, pitch));
		hold(6);
		deck.settle();
	}

	/** Доля неба в середине снимка: смотрят вниз, и небо там видно только сквозь дыры в земле. */
	private static double sky(Path shot) {
		return Frames.sky(shot, 0.2, 0.2, 0.8, 0.95);
	}
}
