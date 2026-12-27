package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.gametest.Shipyard;
import java.nio.file.Path;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.MixinEnvironment;

/** Вода и лава глазами игрока: в сухом трюме моря не видно, а натёкшее видно, и поверхность у него ровная при любом крене. */
public class WaterClientTest implements FabricClientGameTest {
	/** Глаза наблюдателя выше его ног, блоков. */
	private static final double EYES = 1.62;

	private ClientGameTestContext context;
	private TestServerContext server;
	private Deck deck;

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("water")) {
			return;
		}
		this.context = context;
		context.runOnClient(client -> MixinEnvironment.getCurrentEnvironment().audit());
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			server = game.getServer();
			deck = new Deck(context, server);
			run("gamerule minecraft:advance_time false", "time set 6000", "weather clear", "gamemode spectator @a");
			context.runOnClient(client -> client.options.hideGui = true);

			// море в каменном ящике и корпус в нём; каменное днище погружает его на четыре блока из шести
			run("fill -14 -60 -14 14 -53 14 stone_bricks", "fill -13 -60 -13 13 -53 13 water", "fill -13 -53 -13 13 -53 13 air",
					"fill -4 -57 -3 4 -52 3 oak_planks", "fill -4 -57 -3 4 -57 3 stone_bricks", "fill -3 -56 -2 3 -52 2 air",
					"fill -2 -55 3 2 -54 3 glass", "fill 4 -55 -1 4 -54 1 blue_stained_glass",
					"setblock -3 -56 -2 glowstone", "setblock 3 -56 -2 oak_fence", "setblock 3 -56 2 oak_slab", "tp @a 0.5 -46 7.5 180 60");
			context.waitTicks(20);
			Drawn.await(context);
			server.runCommand("construct launch -4 -57 -3");
			context.waitFor(client -> !ClientConstructs.of(client.level).isEmpty());
			hold(15);

			// сверху в трюм
			look(0.5, 13, 7.5, 180, 60);
			double dry = blue(shot("0-dry"));
			look(0.5, 3, 0, 0, 0);
			fog(FogType.NONE, "в сухом трюме");
			shot("1-porthole-in");
			look(0.5, 3, 8, 180, 0);
			fog(FogType.WATER, "за бортом");
			shot("2-porthole-out");
			look(-1.5, 3.2, 0.5, 270, 0);
			shot("3-stained-in");

			// трюм залит наполовину
			pour(80);
			hold(10);
			look(0.5, 13, 7.5, 180, 60);
			double wet = blue(shot("4-flooded"));
			System.out.printf("ВОДА: синего в сухом трюме %.1f%%, в залитом %.1f%%%n", dry * 100, wet * 100);
			look(-2, 2, 0.5, 270, 0);
			fog(FogType.WATER, "под водой в трюме");
			shot("5-under");
			look(-2, 4.4, 0.5, 270, 25);
			fog(FogType.NONE, "над водой в трюме");
			shot("6-above");

			// крен
			deck.steer(new Vec3(0, 6, 0), Vec3.ZERO, 34);
			deck.steer(Vec3.ZERO, new Vec3(0, 0, 0.45), 20);
			hold(10);
			look(0.5, 13, 7.5, 180, 60);
			shot("7-tilted");
			look(0.5, 3, 9, 180, 0);
			shot("8-tilted-side");
			deck.steer(Vec3.ZERO, new Vec3(0, 0, -0.45), 20);
			deck.steer(new Vec3(0, -6, 0), Vec3.ZERO, 34);

			// пробоина ниже уровня моря
			pour(-1000);
			hold(5);
			server.runOnServer(minecraft -> {
				ServerLevel level = minecraft.overworld();
				ServerConstruct ship = Deck.of(level);
				level.removeBlock(corner(ship).offset(0, 2, 3), false);
				level.removeBlock(corner(ship).offset(0, 3, 3), false);
			});
			hold(4);
			look(6, 10, 0.5, 90, 38);
			for (int i = 0; i < 4; i++) {
				shot("9-breach-" + i);
				hold(8);
			}

			// внутри набралось до уровня моря: сквозь пробоину вода одна и та же
			pour(200);
			hold(50);
			look(6, 10, 0.5, 90, 38);
			shot("a-level-above");
			look(1, 3, 0.5, 90, 0);
			fog(FogType.WATER, "в залитом трюме");
			shot("a-level-in");
			look(-8, 3, 0.5, 270, 0);
			shot("a-level-out");
			server.runOnServer(minecraft -> {
				ServerLevel level = minecraft.overworld();
				level.setBlockAndUpdate(corner(Deck.of(level)).offset(4, 1, 3), Blocks.SPONGE.defaultBlockState());
			});
			hold(2);
			look(6, 10, 0.5, 90, 38);
			shot("b-sponge");

			// лава непрозрачна и рисуется вместе с камнем, поэтому прячут её отдельно
			server.runOnServer(minecraft -> Shipyard.scrap(Deck.of(minecraft.overworld())));
			context.waitFor(client -> ClientConstructs.of(client.level).isEmpty());
			run("fill 26 -60 -14 54 -53 14 stone_bricks", "fill 27 -60 -13 53 -53 13 lava", "fill 27 -53 -13 53 -53 13 air",
					"fill 36 -57 -3 44 -52 3 stone_bricks", "fill 37 -56 -2 43 -52 2 air", "tp @a 40.5 -46 7.5 180 60");
			context.waitTicks(20);
			Drawn.await(context);
			server.runCommand("construct launch 36 -57 -3");
			context.waitFor(client -> !ClientConstructs.of(client.level).isEmpty());
			hold(15);
			look(0.5, 13, 7.5, 180, 60);
			Path lake = shot("c-lava");
			double inside = Frames.lava(lake, 0.42, 0.36, 0.58, 0.46), outside = Frames.lava(lake, 0.1, 0.65, 0.2, 0.75);
			System.out.printf("ЛАВА: в трюме %.1f%%, за бортом %.1f%%%n", inside * 100, outside * 100);
			Chosen.looks(outside > 0.9, "лавы за бортом всего %.1f%%", outside * 100);
			Chosen.looks(inside < 0.02, "в сухом трюме %.1f%% лавы", inside * 100);
			Chosen.looks(dry < 0.02, "в сухом трюме синего %.1f%%: видно море", dry * 100);
			Chosen.looks(wet > 0.6, "в залитом трюме синего всего %.1f%%", wet * 100);
		}
	}

	private void run(String... commands) {
		for (String command : commands) {
			server.runCommand(command);
		}
	}

	/** Корабль стоит на месте столько тиков. */
	private void hold(int ticks) {
		deck.steer(Vec3.ZERO, Vec3.ZERO, ticks);
	}

	private Path shot(String name) {
		return context.takeScreenshot("water-" + name);
	}

	private static BlockPos corner(ServerConstruct ship) {
		return ship.zero.offset(BlockPos.containing(ship.box().getMinPosition()));
	}

	private void pour(float blocks) {
		server.runOnServer(minecraft -> {
			ServerConstruct ship = Deck.of(minecraft.overworld());
			ServerConstructs.of(minecraft.overworld()).pour(corner(ship).offset(4, 2, 3), Fluids.WATER, blocks);
		});
	}

	/** Ставит глаза в это место мира, считая от днища корабля под его серединой. */
	private void look(double x, double y, double z, float yaw, float pitch) {
		Vec3 eyes = server.computeOnServer(minecraft -> {
			ServerConstruct ship = Deck.of(minecraft.overworld());
			Vec3 low = ship.box().getMinPosition();
			return ship.frame().out(low.x + 4, low.y, low.z + 3).add(x, y, z);
		});
		server.runCommand(String.format(Locale.ROOT, "tp @a %.3f %.3f %.3f %.1f %.1f", eyes.x, eyes.y - EYES, eyes.z, yaw, pitch));
		hold(4);
		deck.settle();
	}

	/** Чем камера считает то, в чём она. */
	private void fog(FogType expected, String where) {
		FogType seen = context.computeOnClient(client -> client.gameRenderer.getMainCamera().getFluidInCamera());
		check(seen == expected, "%s камера видит %s", where, seen);
	}

	/** Доля синего посреди снимка. */
	private static double blue(Path shot) {
		return Frames.blue(shot, 0.42, 0.36, 0.58, 0.46);
	}
}
