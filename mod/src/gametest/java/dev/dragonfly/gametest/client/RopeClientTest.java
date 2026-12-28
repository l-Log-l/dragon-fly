package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.physics.Body;
import dev.dragonfly.api.physics.Hook;
import dev.dragonfly.api.physics.Rope;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.client.rope.Line;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.minecraft.client.CameraType;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/** Верёвка глазами игрока: провисает, лежит, огибает балку, тянется из руки, поддаётся рукам и рвётся. */
public class RopeClientTest implements FabricClientGameTest {
	/** Трава. */
	private static final double GROUND = -60;
	private static final BlockPos LOOSE = new BlockPos(0, -59, 0), LIES = new BlockPos(0, -60, 4), HANGS = new BlockPos(1, -60, 14), WINCH = new BlockPos(14, -60, 10);
	private static final BlockPos CRATE = new BlockPos(14, -49, 0), ISLE = new BlockPos(4, -52, 12);
	private ClientGameTestContext context;
	private TestServerContext server;

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("rope")) {
			return;
		}
		this.context = context;
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			server = game.getServer();
			run("gamerule minecraft:advance_time false", "gamerule minecraft:random_tick_speed 0", "gamerule minecraft:spawn_mobs false", "time set 2400", "weather clear", "gamemode spectator @a",
					// два столба, столб с камнем, кран и островок
					"fill 0 -60 0 0 -59 0 oak_fence", "fill 8 -60 0 8 -59 0 oak_fence", "setblock 0 -60 4 oak_fence", "setblock 8 -60 4 stone_bricks",
					"fill 11 -60 2 11 -54 2 stripped_spruce_log", "fill 17 -60 2 17 -54 2 stripped_spruce_log", "fill 11 -53 2 17 -53 2 spruce_log[axis=x]", "setblock 14 -60 10 oak_fence",
					"setblock 14 -49 0 barrel[facing=up]", "fill 3 -52 11 5 -52 13 stone_bricks", "fill 3 -51 11 5 -51 13 moss_carpet", "setblock 4 -51 12 oak_sapling", "setblock 1 -60 14 oak_fence",
					"tp @a -5.5 -56 -8.5 -38 14");
			context.waitTicks(20);
			game.getClientWorld().waitForChunksRender();
			UUID crane = server.computeOnServer(minecraft -> tie(minecraft.overworld()));
			context.waitFor(client -> ClientConstructs.of(client.level).all().size() == 2 && Line.all(1).size() == 4);
			context.waitTicks(100);
			Drawn.await(context);
			shot("0-all");
			calm(crane);
			shapes();
			look(new Vec3(-1.6, -58.9, -1.9), new Vec3(0.6, -58.7, 0.5));
			shot("1-post");
			look(new Vec3(4, -59.2, 1.6), new Vec3(4.6, -60, 4.6));
			shot("2-ground");
			look(new Vec3(12.2, -51.6, 5), new Vec3(14.5, -52.6, 2.4));
			shot("3-beam");
			look(new Vec3(13, -56.4, -1.6), new Vec3(14.5, -57, 1.7));
			shot("4-crate");
			look(new Vec3(1.4, -56.6, 9.4), new Vec3(3.2, -55, 12.5));
			shot("5-isle");
			look(new Vec3(-44, -44, -40), new Vec3(8, -57, 4));
			context.waitTicks(40);
			Drawn.await(context);
			shot("6-far");
			hands();
			tears(crane);
		}
	}

	private UUID tie(ServerLevel level) {
		try {
			Construct isle = Construct.launch(level, ISLE), crate = Construct.launch(level, CRATE);
			isle.body().setPinned(true);
			Rope.tie(Hook.block(LOOSE), Hook.block(new BlockPos(8, -59, 0))).length(8.4).add(level);
			Rope.tie(Hook.block(LIES), Hook.block(new BlockPos(8, -60, 4), Direction.WEST)).length(12).add(level);
			Rope.tie(Hook.block(HANGS), Hook.block(yard(isle, ISLE), Direction.DOWN)).length(10).add(level);
			return Rope.tie(Hook.block(WINCH), Hook.block(yard(crate, CRATE), Direction.UP)).length(16).add(level).uuid();
		} catch (AssemblyException refused) {
			throw new AssertionError(refused.reason().getString());
		}
	}

	private static BlockPos yard(Construct ship, BlockPos pos) {
		return BlockPos.containing(ship.toYard(Vec3.atCenterOf(pos)));
	}

	private void run(String... commands) {
		for (String command : commands) {
			server.runCommand(command);
		}
	}

	private Path shot(String name) {
		return context.takeScreenshot(TestScreenshotOptions.of("rope-" + name).withSize(1280, 720));
	}

	private void look(Vec3 from, Vec3 to) {
		run("tp @a %.2f %.2f %.2f".formatted(from.x, from.y - 1.62, from.z).replace(',', '.'));
		context.waitTicks(3);
		context.runOnClient(client -> client.player.lookAt(EntityAnchorArgument.Anchor.EYES, to));
		context.waitTicks(3);
	}

	private Line from(BlockPos cell) {
		return context.computeOnClient(client -> Line.from(cell));
	}

	private List<Line> lines() {
		return context.computeOnClient(client -> Line.all(1));
	}

	/** Груз качается долго, а сравнивать показанное с движком можно, только когда он стоит. */
	private void calm(UUID crane) {
		for (int i = 0; i < 60; i++) {
			server.runOnServer(minecraft -> {
				Body load = load(minecraft, crane);
				load.setVelocity(load.velocity().scale(0.87));
				load.setSpin(load.spin().scale(0.87));
			});
			context.waitTick();
		}
		server.runOnServer(minecraft -> load(minecraft, crane).setPinned(true));
		context.waitTicks(20);
	}

	private static Body load(MinecraftServer minecraft, UUID crane) {
		ServerLevel level = minecraft.overworld();
		return Construct.at(level, Rope.get(level, crane).b().pos()).body();
	}

	/** Какой они формы. */
	private void shapes() {
		Line loose = from(LOOSE), lies = from(LIES), hangs = from(HANGS), crane = from(WINCH);
		// провис верёвки, чьи концы на одной высоте, — по формуле цепной линии
		Vec3 from = loose.points().getFirst(), to = loose.points().getLast();
		double span = from.distanceTo(to), x = 1e-3;
		while (Math.sinh(x) / x < 8.4 / span) {
			x += 1e-5;
		}
		double sag = span / (2 * x) * (Math.cosh(x) - 1), seen = from.y - loose.lowest();
		System.out.printf("ВЕРЁВКА: провис %.3f, по формуле %.3f; звеньев %d%n", seen, sag, loose.links());
		check(Math.abs(seen - sag) < 0.05, "провис %.3f вместо %.3f", seen, sag);
		long down = lies.points().stream().filter(at -> at.y < GROUND + 0.12).count();
		System.out.printf("ВЕРЁВКА: на земле %d точек из %d, ниже всех %.4f над землёй%n", down, lies.links(), lies.lowest() - GROUND);
		check(lies.lowest() > GROUND + 0.04, "верёвка ушла в землю: %.3f", lies.lowest() - GROUND);
		check(down > lies.links() / 2, "на земле лежит только %d точек из %d", down, lies.links());
		check(hangs.lowest() > GROUND + 0.04, "верёвка островка ушла в землю: %.3f", hangs.lowest() - GROUND);
		// через балку она идёт там же, где её ведёт движок
		List<Vec3> path = server.computeOnServer(minecraft -> Rope.at(minecraft.overworld(), WINCH).getFirst().path());
		check(path.size() >= 4, "изгибов на балке %d", path.size() - 2);
		double off = path.stream().mapToDouble(crane::away).max().orElseThrow();
		System.out.printf("ВЕРЁВКА: через балку %d изгиба, от пути движка до %.3f%n", path.size() - 2, off);
		check(off < 0.03, "от пути движка %.3f", off);
		System.out.printf("ВЕРЁВКА: спят %s%n", lines().stream().map(line -> line.still() ? "да" : "нет").toList());
	}

	/** Вяжет игрок: щёлкнул, отошёл, щёлкнул. Потом тянет. */
	private void hands() {
		run("gamemode creative @a", "item replace entity @a weapon.mainhand with dragonfly:rope", "setblock 0 -60 -6 oak_fence", "setblock 5 -60 -9 oak_planks", "tp @a 1.5 -60 -8.5");
		context.waitTicks(3);
		aim(new Vec3(0.5, -59.3, -5.5));
		context.getInput().pressKey(options -> options.keyUse);
		context.waitFor(client -> Line.all(1).size() == 5);
		run("tp @a 3.5 -60 -12");
		context.waitTicks(4);
		aim(new Vec3(0.5, -59.5, -5.5));
		context.waitTicks(30);
		shot("7-hand");
		Line held = lines().getLast();
		double hand = context.computeOnClient(client -> client.player.getRopeHoldPosition(1).distanceTo(held.points().getLast()));
		check(hand < 0.01, "до руки %.3f", hand);
		context.runOnClient(client -> client.options.setCameraType(CameraType.THIRD_PERSON_BACK));
		context.waitTicks(3);
		shot("8-behind");
		context.runOnClient(client -> client.options.setCameraType(CameraType.FIRST_PERSON));
		run("tp @a 6.5 -60 -11");
		context.waitTicks(4);
		aim(new Vec3(5.5, -59.5, -9));
		context.getInput().pressKey(options -> options.keyUse);
		context.waitTicks(40);
		check(lines().size() == 5, "верёвок %d", lines().size());
		run("item replace entity @a weapon.mainhand with air");
		context.waitTicks(3);

		// под прицелом: сначала узел, потом сама верёвка
		Line line = lines().getLast();
		aim(line.points().getLast());
		context.waitTicks(3);
		shot("9-knot");
		aim(line.points().get(line.points().size() * 2 / 3));
		context.waitTicks(3);
		shot("10-aim");
		// завязал он её почти внатяг: сперва отпустить, потом подтянуть
		context.getInput().holdKey(options -> options.keyShift);
		double before = line.length(), slack = pull();
		context.getInput().releaseKey(options -> options.keyShift);
		context.waitTicks(3);
		// до середины отпущенной отсюда уже не дотянуться
		List<Vec3> loose = lines().getLast().points();
		aim(loose.get(loose.size() * 5 / 6));
		double tight = pull();
		shot("11-pull");
		System.out.printf("ВЕРЁВКА: в руках была %.2f, отпущена до %.2f, подтянута до %.2f%n", before, slack, tight);
		check(slack > before + 0.5 && tight < slack - 0.5, "верёвка не поддалась рукам: %.2f, %.2f, %.2f", before, slack, tight);
	}

	/** Тянет ту, что под прицелом; сколько её осталось. */
	private double pull() {
		context.getInput().holdKey(options -> options.keyUse);
		context.waitTicks(30);
		context.getInput().releaseKey(options -> options.keyUse);
		context.waitTicks(20);
		return lines().getLast().length();
	}

	private void aim(Vec3 at) {
		context.waitTicks(1);
		context.runOnClient(client -> client.player.lookAt(EntityAnchorArgument.Anchor.EYES, at));
		context.waitTicks(1);
	}

	/** Перерезали под грузом: ящик падает, обрывки хлещут и тают. */
	private void tears(UUID crane) {
		run("gamemode spectator @a");
		look(new Vec3(6, -53.5, -4), new Vec3(14.5, -56, 4));
		context.waitTicks(10);
		context.runOnClient(client -> client.options.hideGui = true);
		server.runOnServer(minecraft -> {
			load(minecraft, crane).setPinned(false);
			Rope rope = Rope.get(minecraft.overworld(), crane);
			rope.cut(rope.path().get(1).lerp(rope.path().get(0), 0.3));
		});
		context.waitFor(client -> !Line.whips(1).isEmpty());
		List<Integer> many = new ArrayList<>();
		for (int i = 0; i < 9; i++) {
			many.add(context.computeOnClient(client -> Line.whips(1).size()));
			shot("12-torn-" + i);
			context.waitTicks(i < 4 ? 0 : 3);
		}
		System.out.printf("ВЕРЁВКА: обрывков по снимкам %s%n", many);
		check(many.getFirst() == 2, "обрывков %d", many.getFirst());
		context.waitTicks(60);
		check(context.computeOnClient(client -> Line.whips(1).isEmpty()), "обрывки так и не растаяли");
		check(lines().size() == 4, "верёвок осталось %d", lines().size());
	}
}
