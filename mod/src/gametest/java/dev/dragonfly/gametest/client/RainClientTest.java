package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.ServerConstruct;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.state.WeatherRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Дождь и снег глазами игрока: в каюте и под кораблём сухо, на палубе льёт и брызжет. И трава на корабле того же цвета, что под ним. */
public class RainClientTest implements FabricClientGameTest {
	private static final double EYES = 1.62;

	private ClientGameTestContext context;
	private TestServerContext server;
	private Deck deck;

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("rain")) {
			return;
		}
		this.context = context;
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			server = game.getServer();
			deck = new Deck(context, server);
			run("gamerule minecraft:advance_time false", "gamerule minecraft:advance_weather false", "time set 6000", "weather rain", "gamemode spectator @a");
			context.runOnClient(client -> client.options.hideGui = true);

			// палуба 13×13, на ней чёрная каюта 5×4×5 внутри: на чёрном видно каждую струю
			run("fill -6 -56 -6 6 -56 6 oak_planks", "fill -5 -55 -5 1 -50 1 black_concrete hollow", "fill -2 -54 1 -1 -53 1 air",
					"fill 3 -55 -5 5 -55 -5 oak_slab", "setblock 5 -55 0 campfire",
					"fillbiome 28 -60 -20 60 -40 20 minecraft:swamp", "tp @a 0.5 -46 12.5 180 45");
			context.waitTicks(20);
			context.waitFor(client -> client.levelRenderer.hasRenderedAllSections());
			server.runCommand("construct launch 0 -56 0");
			context.waitFor(client -> !ClientConstructs.of(client.level).isEmpty());
			// грунт при сборке остаётся на земле, поэтому трава появляется уже на палубе
			server.runOnServer(minecraft -> {
				BlockPos corner = turf(Deck.of(minecraft.overworld()));
				BlockPos.betweenClosed(corner, corner.offset(2, 0, 2)).forEach(pos -> minecraft.overworld().setBlockAndUpdate(pos, Blocks.GRASS_BLOCK.defaultBlockState()));
			});
			hold(100);
			float rain = context.computeOnClient(client -> client.level.getRainLevel(1));
			check(rain > 0.99, "дождь ещё не разошёлся: %.2f", rain);

			double inside = 0;
			look(0.5, 5, 14, 180, 20);
			shot("0-whole");
			double wall = outside("1-wall");
			inside = Math.max(inside, inside("2-cabin"));
			look(3.5, 3.4, 5.5, 180, 40);
			shot("3-splashes");
			look(0, -2, 0, 45, 0);
			shot("4-under");
			cost("ровно");

			// крен
			deck.steer(Vec3.ZERO, new Vec3(0, 0, 0.35), 20);
			hold(4);
			double tiltedWall = outside("5-tilted-wall");
			inside = Math.max(inside, inside("6-tilted-cabin"));
			look(0.5, 5, 14, 180, 20);
			shot("7-tilted-whole");
			cost("с креном");
			// на ходу, пока он качается
			deck.steer(Vec3.ZERO, new Vec3(0.5, 0.4, -0.5), 6);
			inside = Math.max(inside, inside("8-rolling-cabin", new Vec3(0.5, 0.4, -0.5)));
			deck.steer(Vec3.ZERO, new Vec3(-0.5, -0.4, -0.2), 7);

			// болото: трава на корабле желтеет вслед за землёй под ним
			look(4, 9, 4, 0, 89);
			int[] plains = Frames.mean(shot("9-plains"), 0.47, 0.45, 0.53, 0.55);
			int before = grass();
			deck.steer(new Vec3(10, 0, 0), Vec3.ZERO, 88);
			hold(50);
			look(4, 9, 4, 0, 89);
			int[] swamp = Frames.mean(shot("10-swamp"), 0.47, 0.45, 0.53, 0.55);
			int after = grass(), ground = context.computeOnClient(client -> client.level.getBlockTint(Constructs.place(client.level, turf(Deck.of(client))), BiomeColors.GRASS_COLOR_RESOLVER));
			System.out.printf("ДОЖДЬ: трава %s и %s, на снимке %s и %s%n", Integer.toHexString(before), Integer.toHexString(after), Arrays.toString(plains), Arrays.toString(swamp));

			// снег
			run("fillbiome 28 -60 -20 60 -40 20 minecraft:snowy_plains");
			hold(60);
			look(0.5, 5, 14, 180, 20);
			shot("11-snow-whole");
			double snow = inside("12-snow-cabin");
			look(-2.5, 3.4, -2.5, 20, 5);
			shot("13-snow-door");

			System.out.printf("ДОЖДЬ: на чёрной стене снаружи дождя %.2f%% и %.2f%%, внутри %.3f%%; снега внутри %.3f%%%n", wall * 100, tiltedWall * 100, inside * 100, snow * 100);
			check(wall > 0.02 && tiltedWall > 0.02, "на палубе дождя почти не видно: %.2f%% и %.2f%%", wall * 100, tiltedWall * 100);
			check(inside < 0.0005, "в каюте дождь: %.3f%%", inside * 100);
			check(snow < 0.0005, "в каюте снег: %.3f%%", snow * 100);
			check(before != after && Math.abs(ARGB.red(after) - ARGB.red(ground)) <= 6 && Math.abs(ARGB.green(after) - ARGB.green(ground)) <= 6, "трава над болотом %s, а должна быть %s", Integer.toHexString(after), Integer.toHexString(ground));
			check(plains[1] - swamp[1] > 20, "на снимке трава не сменила цвет");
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
		return context.takeScreenshot("rain-" + name);
	}

	/** Какую долю чёрной восточной стены каюты закрывают струи, если смотреть на неё с палубы. */
	private double outside(String name) {
		look(4.8, 3.2, -1.5, 90, 0);
		return Frames.bright(shot(name), 0.35, 0.3, 0.65, 0.6);
	}

	/** То же внутри, вдали от двери. */
	private double inside(String name) {
		return inside(name, Vec3.ZERO);
	}

	private double inside(String name, Vec3 spin) {
		look(-0.2, 3.4, -0.2, 135, -5, spin);
		return Frames.bright(shot(name), 0.1, 0.1, 0.9, 0.7);
	}

	private void look(double x, double y, double z, float yaw, float pitch) {
		look(x, y, z, yaw, pitch, Vec3.ZERO);
	}

	/** Ставит глаза в это место корабля, считая от середины его палубы, как бы он ни накренился. */
	private void look(double x, double y, double z, float yaw, float pitch, Vec3 spin) {
		Vec3 eyes = server.computeOnServer(minecraft -> {
			ServerConstruct ship = Deck.of(minecraft.overworld());
			Vec3 low = ship.box().getMinPosition();
			return ship.frame().out(low.x + 6.5 + x, low.y + y, low.z + 6.5 + z);
		});
		server.runCommand(String.format(Locale.ROOT, "tp @a %.3f %.3f %.3f %.1f %.1f", eyes.x, eyes.y - EYES, eyes.z, yaw, pitch));
		deck.steer(Vec3.ZERO, spin, 3);
	}

	/** Угол лужайки 3×3 на палубе. */
	private static BlockPos turf(Construct ship) {
		return ship.zero.offset(BlockPos.containing(ship.box().getMinPosition())).offset(9, 1, 9);
	}

	/** Цвет травы на корабле, каким его видит игра. */
	private int grass() {
		return context.computeOnClient(client -> client.level.getBlockTint(turf(Deck.of(client)), BiomeColors.GRASS_COLOR_RESOLVER));
	}

	/** Во что обходится дождь за кадр: у корабля и там, где кораблей нет. */
	private void cost(String what) {
		look(0.5, 5, 0.5, 180, 20);
		double[] spent = context.computeOnClient(client -> {
			WeatherEffectRenderer renderer = new WeatherEffectRenderer();
			WeatherRenderState state = new WeatherRenderState();
			Vec3 eye = client.gameRenderer.getMainCamera().position();
			double[] best = {Double.MAX_VALUE, Double.MAX_VALUE};
			for (int i = 0; i < 400; i++) {
				for (int place = 0; place < 2; place++) {
					long start = System.nanoTime();
					renderer.extractRenderState(client.level, 5, 0.5F, eye.add(place * 48, 0, 0), state);
					best[place] = Math.min(best[place], (System.nanoTime() - start) / 1e6);
					state.reset();
				}
			}
			return best;
		});
		System.out.printf("ДОЖДЬ: столбцы за кадр %s — %.3f мс у корабля и %.3f мс вдали от него%n", what, spent[0], spent[1]);
	}
}
