package dev.dragonfly.cookbook.gametest;

import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.physics.Hook;
import dev.dragonfly.api.physics.Joint;
import dev.dragonfly.api.physics.Rope;
import dev.dragonfly.cookbook.Homes;
import dev.dragonfly.cookbook.Meteor;
import dev.dragonfly.cookbook.ShipNames;
import dev.dragonfly.cookbook.Snake;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.CloudStatus;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Вся книга разом, как её увидит игрок. И дом на корабле, который уплыл за полторы тысячи блоков. */
public class KitchenTest implements FabricClientGameTest {
	private ClientGameTestContext context;
	private TestServerContext server;

	@Override
	public void runTest(ClientGameTestContext context) {
		this.context = context;
		context.runOnClient(client -> client.options.cloudStatus().set(CloudStatus.OFF));
		try (TestSingleplayerContext game = context.worldBuilder().create()) {
			server = game.getServer();
			run("gamerule minecraft:advance_time false", "gamerule minecraft:random_tick_speed 0", "gamerule minecraft:spawn_mobs false", "gamerule minecraft:command_block_output false", "weather clear", "time set 3000",
					"gamemode spectator @a", "tp @a 0.5 -49 21.5 180 22");
			game.getClientWorld().waitForChunksRender();
			kitchen();
			airship();
			home();
			run("tick freeze");
			context.waitTicks(3);
		}
	}

	private void run(String... commands) {
		for (String command : commands) {
			server.runCommand(command);
		}
	}

	private static void say(String what, Object... values) {
		System.out.println("КНИГА: " + String.format(Locale.ROOT, what, values));
	}

	private static void check(boolean right, String problem, Object... values) {
		if (!right) {
			throw new AssertionError(String.format(Locale.ROOT, problem, values));
		}
	}

	private static ServerPlayer player(ServerLevel level) {
		return level.players().getFirst();
	}

	/** Спускает то, что стоит на этом месте. */
	private static Construct launch(ServerLevel level, int x, int y, int z) {
		try {
			return Construct.launch(level, new BlockPos(x, y, z));
		} catch (AssemblyException refused) {
			throw new AssertionError(refused.reason().getString());
		}
	}

	private static double position(ServerLevel level, int x, int y, int z) {
		return Joint.at(level, new BlockPos(x, y, z)).getFirst().position();
	}

	private void kitchen() {
		// мельница: подшипник на башне, на нём ось, на оси крылья
		run("fill -14 -60 -1 -12 -55 -1 stone_bricks", "setblock -13 -54 -1 dragonfly_cookbook:bearing[facing=south]", "setblock -13 -54 0 stripped_oak_log[axis=z]", "fill -16 -54 1 -10 -54 1 oak_planks",
				"fill -13 -57 1 -13 -51 1 oak_planks", "fill -16 -53 1 -14 -53 1 white_wool", "fill -12 -55 1 -10 -55 1 white_wool", "fill -12 -53 1 -12 -51 1 white_wool", "fill -14 -57 1 -14 -55 1 white_wool");
		// лифт: на столбе площадка с перилами, а ехать ей на пятый этаж — от красного камня к лифту дотянет столько
		run("setblock -5 -60 0 dragonfly_cookbook:lift", "setblock -5 -59 0 iron_block", "fill -6 -58 -1 -4 -58 1 spruce_planks", "fill -6 -57 -1 -4 -57 1 spruce_fence", "fill -5 -57 0 -5 -57 1 air",
				"fill -5 -60 -11 -5 -60 -1 redstone_wire");
		// кран: на стреле лебёдка, под ней ящик
		run("fill 2 -60 -2 2 -51 -2 dark_oak_log", "fill 2 -51 -1 2 -51 0 dark_oak_log[axis=z]", "setblock 2 -51 1 dragonfly_cookbook:winch[facing=down]", "fill 1 -60 1 2 -59 2 barrel");
		// магнит: такая же стрела, а внизу железо
		run("fill 8 -60 -2 8 -55 -2 dark_oak_log", "fill 8 -55 -1 8 -55 0 dark_oak_log[axis=z]", "setblock 8 -55 1 dragonfly_cookbook:magnet[facing=down]", "setblock 8 -60 1 iron_block",
				"setblock 5 -60 1 dragonfly_cookbook:gyroscope");
		// корабль с именем
		run("fill 12 -54 -1 17 -54 1 spruce_planks", "fill 12 -53 -1 17 -53 1 spruce_slab", "fill 13 -53 0 16 -53 0 air", "fill 15 -53 0 15 -49 0 spruce_fence", "fill 15 -52 -1 15 -50 1 white_wool");
		server.runOnServer(minecraft -> {
			ServerLevel level = minecraft.overworld();
			Construct crate = launch(level, 2, -59, 1);
			Rope.tie(Hook.block(new BlockPos(2, -51, 1), Direction.DOWN), Hook.block(crate.toYard(new BlockPos(2, -59, 1)), Direction.UP)).add(level);
			launch(level, 8, -60, 1);
			Construct boat = launch(level, 12, -54, 0);
			boat.set(ShipNames.NAME, "Ласточка");
			boat.body().setGravity(0);
			try {
				Snake.lay(level, new Vec3(-2.5, -59.5, 9.5), 12);
			} catch (AssemblyException refused) {
				throw new AssertionError(refused.reason().getString());
			}
		});
		context.waitTicks(20);
		context.runOnClient(client -> client.gui.getChat().clearMessages(true));
		context.takeScreenshot("0-ready");
		run("setblock -13 -54 -2 redstone_block", "setblock -5 -60 -12 redstone_block", "setblock 2 -50 1 redstone_block", "setblock 8 -54 1 redstone_block");
		server.runOnServer(minecraft -> {
			try {
				Meteor.fall(minecraft.overworld(), new Vec3(-1.5, -61, -22.5));
			} catch (AssemblyException refused) {
				throw new AssertionError(refused.reason().getString());
			}
		});
		for (int i = 1; i <= 5; i++) {
			context.waitTicks(i < 5 ? 11 : 60);
			context.takeScreenshot(i + "-works");
		}
		server.runOnServer(minecraft -> {
			ServerLevel level = minecraft.overworld();
			double mill = position(level, -13, -54, -1), lift = position(level, -5, -60, 0), rope = Rope.at(level, new BlockPos(2, -51, 1)).getFirst().length();
			boolean held = !Joint.at(level, new BlockPos(8, -55, 1)).isEmpty(), pit = level.getBlockState(new BlockPos(-2, -61, -23)).isAir();
			say("мельница повернулась на %.0f°, лифт на этаже %.2f, верёвки осталось %.2f, железо у магнита: %s, от метеорита яма: %s", mill, lift, rope, held, pit);
			check(mill > 360 && lift > 4 && Math.abs(rope - 1) < 0.1 && held && pit, "на кухне что-то не работает");
		});
	}

	/** Игрок встаёт к штурвалу и ведёт дирижабль клавишами. Пока держит, стоит как вкопанный, а присел — снова ходит, где хочет. */
	private void airship() {
		int x = 60, y = -40;
		run("gamemode creative @a", "place template dragonfly_cookbook:airship %d %d -2".formatted(x - 3, y), "tp @a %d.5 %d 5.6 180 42".formatted(x, y + 1));
		context.waitTicks(20);
		server.runOnServer(minecraft -> launch(minecraft.overworld(), x, y, 5));
		context.waitTicks(20);
		context.getInput().pressKey(options -> options.keyUse);
		context.waitTicks(5);
		run("rotate @p 180 5");
		context.waitTicks(3);
		Vec3 spot = aboard();
		check(spot != null, "к штурвалу не встал: игрок не на корабле");
		// в творческом режиме двойной прыжок — это полёт, а у штурвала прыжок принадлежит кораблю
		context.getInput().holdKeyFor(options -> options.keyJump, 2);
		context.waitTicks(2);
		double worst = 0;
		String[] pictures = {"8-climb", "9-ahead", "10-turn"};
		for (int leg = 0; leg < 3; leg++) {
			// прыжок, потом вперёд, потом вперёд и вправо
			if (leg == 0) {
				context.getInput().holdKey(options -> options.keyJump);
			} else if (leg == 1) {
				context.getInput().releaseKey(options -> options.keyJump);
				context.getInput().holdKey(options -> options.keyUp);
			} else {
				context.getInput().holdKey(options -> options.keyRight);
			}
			for (int t = 0; t < 60; t++) {
				context.waitTick();
				Vec3 own = aboard();
				check(own != null, "рулевой уже не на корабле");
				worst = Math.max(worst, own.distanceTo(spot));
			}
			context.takeScreenshot(pictures[leg]);
			double[] flight = flight();
			say("%s: вперёд %.2f, вверх %.2f, поворот %.1f", pictures[leg], flight[0], flight[1], flight[2]);
			check(leg == 0 ? flight[1] > 4.5 : leg == 1 ? flight[0] > 5 && Math.abs(flight[1]) < 1 : flight[2] < -28, "клавиш не слушается: вперёд %.2f, вверх %.2f, поворот %.1f", flight[0], flight[1], flight[2]);
		}
		double sight = context.computeOnClient(client -> (double) client.player.getFieldOfViewModifier(true, 1));
		check(!context.computeOnClient(client -> client.player.getAbilities().flying), "рулевой улетел от штурвала сам");
		say("рулевой сдвинулся на %.4f, обзор %.3f", worst, sight);
		check(worst < 0.02, "держит штурвал, а сдвинулся на %.3f", worst);
		check(Math.abs(sight - 1) < 0.01, "за штурвалом обзор %.3f, а должен быть обычным", sight);
		// со стороны
		context.runOnClient(client -> client.options.setCameraType(CameraType.THIRD_PERSON_BACK));
		context.waitTicks(2);
		context.takeScreenshot("11-aside");
		context.runOnClient(client -> client.options.setCameraType(CameraType.FIRST_PERSON));
		context.getInput().releaseKey(options -> options.keyUp);
		context.getInput().releaseKey(options -> options.keyRight);
		context.getInput().holdKeyFor(options -> options.keyShift, 3);
		double[] rest = {};
		for (int t = 1; t <= 6; t++) {
			context.waitTicks(20);
			rest = flight();
			say("отпустил %d с назад: вперёд %.3f, вверх %.3f, поворот %.2f, вбок %.3f", t, rest[0], rest[1], rest[2], rest[3]);
		}
		check(Math.abs(rest[0]) + Math.abs(rest[1]) + Math.abs(rest[3]) < 0.1 && Math.abs(rest[2]) < 0.5, "штурвал отпустили, а корабль всё идёт");
		Vec3 before = aboard();
		context.getInput().holdKeyFor(options -> options.keyDown, 10);
		check(aboard() != null && aboard().distanceTo(before) > 1, "штурвал отпустил, а сам не идёт");
		check(context.computeOnClient(client -> client.player.getAbilities().mayfly), "штурвал отпустил, а летать разучился");
		Vec3 helmsman = server.computeOnServer(minecraft -> Construct.under(player(minecraft.overworld())).toWorld(before));
		// весь дирижабль, как висит: на закате, а за штурвалом — манекен
		run("gamemode spectator @a", "time set 12400");
		server.runOnServer(minecraft -> {
			ServerLevel level = minecraft.overworld();
			ServerPlayer player = player(level);
			Construct ship = Construct.under(player) == null ? Construct.all(level).stream().max(Comparator.comparingDouble(one -> one.body().mass())).orElseThrow() : Construct.under(player);
			Vec3 middle = ship.bounds().getCenter(), bow = ship.turnToWorld(Direction.NORTH), side = ship.turnToWorld(Direction.WEST);
			Vec3 eye = middle.add(bow.scale(13)).add(side.scale(10)).add(0, 1.5, 0);
			minecraft.getCommands().performPrefixedCommand(minecraft.createCommandSourceStack().withSuppressedOutput(),
					String.format(Locale.ROOT, "summon minecraft:mannequin %.2f %.2f %.2f {Rotation:[%.1ff,0f],immovable:1b}", helmsman.x, helmsman.y, helmsman.z, Math.toDegrees(Math.atan2(-bow.x, bow.z))));
			Vec3 look = middle.subtract(eye.add(0, player.getEyeHeight(), 0));
			player.connection.teleport(eye.x, eye.y, eye.z, (float) Math.toDegrees(Math.atan2(-look.x, look.z)), (float) Math.toDegrees(-Math.atan2(look.y, look.horizontalDistance())));
		});
		context.waitTicks(40);
		context.runOnClient(client -> client.gui.getChat().clearMessages(true));
		context.takeScreenshot("12-airship");
		server.runOnServer(minecraft -> Construct.all(minecraft.overworld()).forEach(Construct::remove));
		run("kill @e[type=minecraft:mannequin]", "time set 3000", "tp @a 0.5 -49 21.5 180 22");
		context.waitFor(client -> client.level.hasChunk(0, 0), 400);
		context.waitTicks(20);
	}

	/** Где игрок на корабле, по его собственному мнению. {@code null} — не на корабле. */
	private Vec3 aboard() {
		return context.computeOnClient(client -> {
			Construct ship = Construct.under(client.player);
			return ship == null ? null : ship.toYard(client.player.position());
		});
	}

	/** Ход корабля, на котором игрок: вперёд, вверх, поворот и занос вправо. */
	private double[] flight() {
		return server.computeOnServer(minecraft -> {
			Construct ship = Construct.under(player(minecraft.overworld()));
			return new double[] {ship.velocity().dot(ship.turnToWorld(Direction.NORTH)), ship.velocity().y, ship.body().spin().y, ship.velocity().dot(ship.turnToWorld(Direction.EAST))};
		});
	}

	/** Корабль ушёл вперёд, игрок — в другую сторону, корабль лёг на диск. «Домой» — значит на палубу, и сквозь неё не проваливаются. */
	private void home() {
		run("gamemode survival @a", "gamerule minecraft:fall_damage false", "fill -4 118 -4 4 118 4 oak_planks", "fill -4 119 -4 4 119 4 oak_fence", "fill -3 119 -3 3 119 3 air", "setblock -2 119 0 lantern", "tp @a 1.5 119 1.5 90 20");
		context.waitTicks(20);
		server.runOnServer(minecraft -> {
			ServerLevel level = minecraft.overworld();
			Homes.of(level).set(player(level));
			Construct ship = launch(level, 0, 118, 0);
			ship.body().setGravity(0);
			ship.body().setVelocity(new Vec3(6, 1, 2));
			ship.body().setSpin(new Vec3(0, 20, 0));
		});
		context.waitTicks(60);
		run("tp @a 1500 -60 900 0 15");
		for (int t = 0; !server.computeOnServer(minecraft -> Construct.all(minecraft.overworld()).isEmpty()); t++) {
			check(t < 400, "корабли так и не легли на диск");
			context.waitTick();
		}
		context.waitFor(client -> client.level.hasChunk(1500 >> 4, 900 >> 4) && Construct.all(client.level).isEmpty(), 400);
		run("execute as @a run cookbook home");
		double lowest = 0, worst = 0;
		int here = -1;
		Vec3 place = null;
		for (int t = 0; here < 0 || t < here + 60; t++) {
			check(t < 200, "за %d тиков на корабле не появился", t);
			context.waitTick();
			// где он на корабле — по мнению сервера и по своему собственному
			Vec3 told = server.computeOnServer(minecraft -> {
				Construct ship = Construct.all(minecraft.overworld()).stream().findFirst().orElseThrow();
				return ship.toYard(player(minecraft.overworld()).position()).subtract(Vec3.atLowerCornerOf(BlockPos.containing(ship.yard().getMinPosition())));
			});
			Vec3 own = context.computeOnClient(client -> {
				Construct ship = Construct.under(client.player);
				return ship == null ? null : ship.toYard(client.player.position()).subtract(Vec3.atLowerCornerOf(BlockPos.containing(ship.yard().getMinPosition())));
			});
			if (t < 12) {
				say("тик %d: для сервера %s, для игрока %s", t, told, own);
			}
			lowest = Math.min(lowest, told.y - 1);
			if (own != null && here < 0) {
				here = t;
				context.takeScreenshot("6-home");
			}
			if (own != null && t == here + 5) {
				place = own;
			} else if (place != null) {
				check(own != null, "на тике %d уже не на корабле", t);
				worst = Math.max(worst, own.distanceTo(place));
			}
		}
		context.takeScreenshot("7-home-later");
		say("дома через %d тиков, ниже палубы на %.2f, потом сдвинулся на %.4f", here, -lowest, worst);
		check(lowest > -0.1, "провалился сквозь палубу на %.2f", -lowest);
		check(worst < 0.02, "стоит на палубе, а сдвинулся на %.3f", worst);
	}
}
