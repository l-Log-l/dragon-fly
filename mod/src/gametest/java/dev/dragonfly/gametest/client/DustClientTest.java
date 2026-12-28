package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.client.rubble.Rubble;
import dev.dragonfly.client.rubble.Seen;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.opengl.GL11;

/** Куб обсидиана падает на разное: пылит, крошится и звучит то, во что он врезался. */
public class DustClientTest implements FabricClientGameTest {
	private static final int APART = 40, HIGH = 34;

	/**
	 * Во что врезаться.
	 *
	 * @param voice чем это должно зазвучать
	 * @param high  с какой высоты
	 * @param throwing с какой скоростью бросить вперёд; 0 — упадёт сам
	 * @param built чем застроить место; x отсчитывается от его середины
	 */
	private record Ground(String voice, int high, int throwing, String... built) {
		Ground(String voice, String... built) {
			this(voice, HIGH, 0, built);
		}
	}

	/** Через сколько тиков после удара снимать. */
	private static final List<Integer> SHOTS = List.of(1, 4, 9, 18, 34);
	/** Земля и то, что на неё насыпано. */
	private static final List<Ground> LAND = List.of(
			new Ground("stone", "fill ~-9 -60 -9 ~9 -57 9 stone", "fill ~-9 -56 -9 ~9 -54 -5 andesite"),
			new Ground("soil"),
			new Ground("sand", "fill ~-9 -61 -9 ~9 -57 9 sand"),
			new Ground("gravel", "fill ~-9 -61 -9 ~9 -57 9 gravel"),
			new Ground("snow", "fill ~-9 -60 -9 ~9 -56 9 snow_block"),
			new Ground("ice", "fill ~-9 -60 -9 ~9 -57 9 packed_ice"));
	/** То, что построено или выросло. */
	private static final List<Ground> HOUSES = List.of(
			new Ground("wood", "fill ~-4 -60 -4 ~4 -54 4 oak_planks hollow", "fill ~-4 -58 -3 ~-4 -57 3 glass", "fill ~-1 -58 4 ~1 -57 4 glass"),
			new Ground("metal", "fill ~-6 -60 -6 ~6 -58 6 iron_block"),
			new Ground("glass", "fill ~-4 -60 -4 ~4 -53 4 glass hollow"),
			new Ground("leaves", "fill ~-4 -60 -4 ~4 -53 4 oak_leaves[persistent=true]"),
			new Ground("cloth", "fill ~-6 -60 -6 ~6 -57 6 red_wool"),
			new Ground("jelly", "fill ~-6 -60 -6 ~6 -57 6 honey_block"));
	/** Ночь, закат, дождь, пещера, палуба, скала сбоку и вода: у пыли там всё иначе. */
	private static final List<Ground> PLACES = List.of(
			new Ground("soil", "time set 18000", "setblock ~-5 -60 3 lantern", "setblock ~6 -60 -3 lantern"),
			new Ground("sand", "time set 12500", "fill ~-9 -61 -9 ~9 -57 9 sand"),
			new Ground("stone", "time set 6000", "fill ~-9 -60 -9 ~9 -16 15 stone hollow", "fill ~-9 -59 -8 ~9 -57 9 stone", "setblock ~-5 -56 2 lantern", "setblock ~5 -56 -3 lantern"),
			new Ground("wood", "fill ~-10 -61 -10 ~10 -57 8 stone", "fill ~-9 -60 -9 ~9 -57 7 water", "fill ~-5 -57 -6 ~5 -56 3 oak_planks", "construct assemble ~-5 -57 -6 ~5 -56 3"),
			new Ground("stone", 3, 28, "fill ~-9 -60 -13 ~9 -38 -9 stone"),
			new Ground("soil", "weather rain"));

	@Override
	public void runTest(ClientGameTestContext context) {
		List<Ground> grounds = new ArrayList<>();
		if (Chosen.has("dust")) {
			grounds.addAll(LAND);
		}
		if (Chosen.has("crumbs")) {
			grounds.addAll(HOUSES);
		}
		if (Chosen.has("places")) {
			grounds.addAll(PLACES);
		}
		if (grounds.isEmpty()) {
			return;
		}
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			Boat boat = new Boat(context, game.getServer());
			boat.run("gamerule send_command_feedback false", "time set 3500", "weather clear", "gamemode creative @a");
			// на первых кадрах Java ещё не разогрета, и они обходятся втрое дороже
			frame(context);
			for (int i = 0; i < grounds.size(); i++) {
				fall(context, boat, i * APART, i, grounds.get(i));
			}
			if (Chosen.has("crumbs")) {
				alone(context, boat, grounds.size() * APART, false);
				alone(context, boat, (grounds.size() + 1) * APART, true);
			}
			game.getClientWorld().waitForChunksRender();
		}
	}

	/** Сколько вместе с видеокартой занимает кадр, мс: лучший из многих, чтобы не мешали соседи по машине. */
	private static double frame(ClientGameTestContext context) {
		return context.computeOnClient(client -> {
			long best = Long.MAX_VALUE;
			for (int i = 0; i < 25; i++) {
				long start = System.nanoTime();
				client.gameRenderer.render(client.getDeltaTracker(), true);
				GL11.glFinish();
				best = Math.min(best, System.nanoTime() - start);
			}
			return best / 1e6;
		});
	}

	/**
	 * Одинокое стекло падает и разбивается всё: к тому мигу, когда это показывает экран, его самого у игрока уже нет, а осколки и треск — есть.
	 *
	 * @param company летит ли рядом ещё что-нибудь: без других кораблей экран ничего не ждёт
	 */
	private static void alone(ClientGameTestContext context, Boat boat, int x, boolean company) {
		boat.run("tp @a " + x + ".5 -58 9.5 180 10", "setblock " + x + " -59 9 barrier", "fill %d -61 -5 %d -60 5 obsidian".formatted(x - 5, x + 5));
		context.waitTicks(25);
		Ear ear = new Ear(context);
		if (company) {
			boat.run("setblock %d -30 -9 red_wool".formatted(x), "construct assemble %d -30 -9 %d -30 -9".formatted(x, x));
		}
		boat.run("setblock %d -40 0 glass".formatted(x), "construct assemble %d -40 0 %d -40 0".formatted(x, x));
		int most = 0, near = 0;
		for (int tick = 0; tick < 70; tick++) {
			context.waitTick();
			most = Math.max(most, context.computeOnClient(client -> Rubble.of(client.level).size()));
			near = Math.max(near, context.computeOnClient(client -> Seen.near(new Vec3(x + 0.5, -58.5, 0.5), 2)));
		}
		ear.close();
		System.out.printf("ПЫЛЬ стекло само по себе%s: кусков до %d, у места падения %d, слышно %s%n", company ? " при соседе" : "", most, near, ear.sounds.stream().filter(sound -> !sound.name().contains("bits")).toList());
		check(most > 3 && near > 0, "стекло разбилось целиком, а кусков %d, из них где надо — %d", most, near);
		check(!ear.named("impact.glass.debris").isEmpty(), "стекло разбилось целиком, а треска нет: %s", ear.sounds);
	}

	private static void fall(ClientGameTestContext context, Boat boat, int x, int number, Ground ground) {
		boat.run("tp @a " + x + ".5 -52 13.5 180 24");
		for (String order : ground.built) {
			boat.run("execute positioned " + x + " 0 0 run " + order);
		}
		boat.run("setblock " + x + " -53 13 barrier", "tp @a " + x + ".5 -52 13.5 180 24");
		context.waitTicks(25);
		String box = "%d %d -1 %d %d 1".formatted(x - 1, ground.high - 54, x + 1, ground.high - 52);
		Ear ear = new Ear(context);
		boat.run("fill " + box + " obsidian", "construct assemble " + box);
		if (ground.throwing > 0) {
			boat.run("execute positioned %d %d 0 run construct push ~ ~2 ~-%d".formatted(x, ground.high - 53, ground.throwing));
		}
		double[] cost = {0};
		int hit = 0, most = 0;
		long worst = 0, started;
		for (int tick = 1; tick < 80 + 40 && (hit == 0 || tick <= hit + SHOTS.getLast()); tick++) {
			started = System.nanoTime();
			context.waitTick();
			long spent = System.nanoTime() - started;
			hit = hit == 0 && !ear.named(".hit").isEmpty() ? tick : hit;
			if (hit != 0) {
				worst = Math.max(worst, spent);
				most = Math.max(most, context.computeOnClient(client -> Rubble.of(client.level).size()));
				if (tick - hit == 7) {
					cost[0] = frame(context);
				}
				if (tick - hit == 4 && ground == PLACES.get(3)) {
					double up = context.computeOnClient(client -> Seen.above(-56));
					System.out.printf("ПЫЛЬ над пробитой палубой %.0f%% щепок%n", up * 100);
					check(up > 0.25, "куб пробил палубу, а над ней только %.0f%% щепок", up * 100);
				}
				if (SHOTS.contains(tick - hit)) {
					context.takeScreenshot("dust-%d-%s-%02d".formatted(number, ground.voice, tick - hit));
				}
			}
		}
		context.waitTicks(100);
		ear.close();
		ear.write(FabricLoader.getInstance().getGameDir().resolve("debug/%d-%s.wav".formatted(number, ground.voice)));
		List<Ear.Sound> heard = ear.sounds.stream().filter(sound -> !sound.name().contains("bits")).toList();
		System.out.printf(Locale.ROOT, "ПЫЛЬ %s: удар на тике %d, кусков до %d, кадр %.2f мс, а без них %.2f, тик до %.0f мс, осколки %d раз, слышно %s%n", ground.voice, hit, most, cost[0], frame(context), worst / 1e6, ear.named("bits").size(), heard);
		check(hit > 0, "%s: ничего не слышно", ground.voice);
		check(!ear.named("impact." + ground.voice + ".").isEmpty(), "%s звучит как %s", ground.voice, heard);
		check(most > 10, "%s: осколков и пыли всего %d", ground.voice, most);
	}
}
