package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import com.mojang.blaze3d.platform.InputConstants;
import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.client.GunView;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Ride;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.TestInput;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.jspecify.annotations.Nullable;

/** Грави-пушка в руке игрока, кнопка за кнопкой: взять, увести, повернуть, закрепить, бросить — и что он при этом видит. */
public class GripClientTest implements FabricClientGameTest {
	private ClientGameTestContext context;
	private TestServerContext server;
	private TestInput input;
	private Boat boat;

	@Override
	public void runTest(ClientGameTestContext context) {
		this.context = context;
		input = context.getInput();
		if (Chosen.has("grip")) {
			buttons();
		}
		if (Chosen.has("carry")) {
			cases();
		}
	}

	private void open(TestSingleplayerContext game) {
		server = game.getServer();
		boat = new Boat(context, server);
		boat.run("gamerule minecraft:advance_time false", "time set 6000", "weather clear", "gamemode creative @a", "item replace entity @a weapon.mainhand with dragonfly:gravity_gun");
		context.waitTicks(5);
		context.runOnClient(client -> client.gui.getChat().clearMessages(false));
		// первое движение мыши игра после захвата курсора пропускает
		input.moveCursor(1, 0);
	}

	private void buttons() {
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			open(game);
			boat.run("fill -2 -60 9 4 -60 13 oak_planks", "fill -2 -59 9 4 -59 13 oak_fence", "fill -1 -59 10 3 -59 12 air", "setblock 1 -59 11 barrel[facing=up]", "fill 1 -58 11 1 -56 11 oak_log",
					"tp @a 1 -60 1 0 0", "fill 9 -60 8 9 -54 16 stone_bricks");
			boat.run("construct assemble -2 -60 9 4 -56 13");
			context.waitTicks(20);
			game.getClientWorld().waitForChunksRender();

			// под прицелом: видно, за что возьмётся
			Vec3 grip = new Vec3(1.5, -59.5, 9.1);
			boat.look(grip);
			context.waitTicks(3);
			context.takeScreenshot("grip-0-aim");
			input.pressKey(options -> options.keyUse);
			context.waitTicks(4);
			check(held(), "не взялась");
			check(context.computeOnClient(client -> GunView.get().held() != null), "сервер дал, а у игрока в руке пусто");
			context.takeScreenshot("grip-1-taken");

			// взгляд ушёл вверх: ноша отстаёт, и луч гнётся
			boat.look(new Vec3(1.5, -53, 9.5));
			context.waitTicks(4);
			context.takeScreenshot("grip-2-bent");
			context.waitTicks(40);
			context.takeScreenshot("grip-3-holds");
			double off = away();
			check(off < 0.1, "до прицела %.2f блока", off);

			// колесо: дальше, а слот тот же
			double near = reach();
			input.scroll(5);
			context.waitTicks(40);
			check(reach() > near * 1.6, "колесо увело с %.1f до %.1f", near, reach());
			check(context.computeOnClient(client -> client.player.getInventory().getSelectedSlot()) == 0, "колесо сменило слот");
			input.scroll(-4);

			// мышь с клавишей поворота: голова стоит, ноша крутится, а чужое на той же клавише молчит
			KeyMapping same = context.computeOnClient(client -> new KeyMapping("key.dragonfly-test.same", InputConstants.KEY_R, KeyMapping.Category.MISC));
			float yaw = context.computeOnClient(client -> client.player.getYRot());
			input.holdKey(GunView.TURN);
			context.waitTicks(2);
			move(14, 0);
			context.takeScreenshot("grip-4-turning");
			move(0, 8);
			context.waitTicks(30);
			check(context.computeOnClient(client -> !same.isDown() && !same.consumeClick()), "клавиша поворота досталась и чужому");
			input.releaseKey(GunView.TURN);
			check(context.computeOnClient(client -> client.player.getYRot()) == yaw, "вместе с ношей повернулась и голова");
			context.takeScreenshot("grip-5-turned");
			// 140 точек вправо — 42° вокруг вертикали, а потом 80 вниз — 24° ближней стороной вниз; игрок смотрит на юг, и справа от него запад
			Quaterniond turn = turn(), want = new Quaterniond().rotateX(Math.toRadians(-24)).rotateY(Math.toRadians(42));
			check(apart(turn, want) < 0.02, "повернулась не так: %s, а надо %s", turn, want);

			// коротко — выровнять, ещё раз — четверть оборота
			input.pressKey(GunView.TURN);
			context.waitTicks(40);
			check(apart(turn(), new Quaterniond()) < 0.02, "не выровнялась: %s", turn());
			input.pressKey(GunView.TURN);
			context.waitTicks(40);
			check(apart(turn(), new Quaterniond().rotateY(-Math.PI / 2)) < 0.02, "не на четверть: %s", turn());

			// от третьего лица и ночью
			context.runOnClient(client -> client.options.setCameraType(CameraType.THIRD_PERSON_BACK));
			context.waitTicks(3);
			context.takeScreenshot("grip-6-behind");
			context.runOnClient(client -> client.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
			context.waitTicks(3);
			context.takeScreenshot("grip-7-front");
			context.runOnClient(client -> client.options.setCameraType(CameraType.FIRST_PERSON));
			boat.run("time set 18000");
			context.waitTicks(5);
			context.takeScreenshot("grip-8-night");
			boat.run("time set 6000");

			// за стену: луч сквозь неё виден бледно
			boat.look(new Vec3(14, -56, 11));
			context.waitTicks(30);
			context.takeScreenshot("grip-9-wall");
			boat.look(new Vec3(1.5, -54, 11));
			context.waitTicks(30);

			// закрепить на ходу и снова взять
			input.pressKey(options -> options.keyPickItem);
			context.waitTicks(5);
			check(!held() && on(ServerConstruct::pinned), "не закрепилась");
			check(context.computeOnClient(client -> GunView.get().held() == null), "закрепилась, а луч остался");
			context.takeScreenshot("grip-10-pinned");
			double high = on(raft -> raft.frame().y);
			context.waitTicks(20);
			check(on(raft -> raft.frame().y) == high, "закреплённая сдвинулась");
			input.holdKeyFor(options -> options.keyUse, 15);
			context.waitTicks(4);
			check(!held() && !on(ServerConstruct::pinned), "отпустил кнопку, а ноша в руке");
			// без ноши клавиша снова общая; но если ношу отпустили, не отпустив её, игра ещё долго повторяет нажатия, и чужому они не нужны
			input.pressKey(GunView.TURN);
			check(context.computeOnClient(client -> same.consumeClick() && !same.consumeClick()), "без ноши клавиша поворота чужому не досталась");

			// бросить
			context.waitTicks(2);
			input.pressKey(options -> options.keyUse);
			context.waitTicks(10);
			check(held(), "падающая не взялась");
			input.holdKey(GunView.TURN);
			input.pressKey(options -> options.keyAttack);
			context.waitTicks(2);
			context.runOnClient(client -> KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(InputConstants.KEY_R)));
			check(context.computeOnClient(client -> GunView.get().held() == null && !same.consumeClick()), "клавишу ещё не отпустили, а она уже чужая");
			input.releaseKey(GunView.TURN);
			context.takeScreenshot("grip-11-thrown");
			check(!held() && on(raft -> raft.velocity().length()) > 10, "не бросилась");
			System.out.println("ГРАВИ-ПУШКА: кнопки работают");
		}
	}

	private void cases() {
		TestWorldSave save;
		Map<UUID, Double> hung;
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			open(game);
			// сломалась посередине: в руке остаётся свой кусок
			boat.run("fill -5 -60 20 5 -60 20 spruce_planks", "tp @a 0 -60 12 0 0", "construct assemble -5 -60 20 5 -60 20");
			context.waitTicks(20);
			game.getClientWorld().waitForChunksRender();
			boat.look(new Vec3(-4.5, -59.5, 20.2));
			context.waitTicks(3);
			input.pressKey(options -> options.keyUse);
			context.waitTicks(3);
			check(held(), "балка не взялась");
			boat.look(new Vec3(-4.5, -56, 20.5));
			context.waitTicks(25);
			long whole = context.computeOnClient(client -> GunView.get().held().id);
			server.runOnServer(minecraft -> {
				ServerConstruct beam = held(minecraft);
				BlockPos cut = BlockPos.of(beam.cells().longStream().filter(cell -> BlockPos.getX(cell) == beam.zero.getX() + beam.box().minX + 4).findFirst().orElseThrow());
				minecraft.overworld().destroyBlock(cut, false);
			});
			context.waitTicks(12);
			context.takeScreenshot("carry-0-broken");
			long piece = context.computeOnClient(client -> {
				ClientConstruct now = GunView.get().held();
				return now == null ? 0 : now.id;
			});
			check(piece != 0 && piece != whole, "в руке %d, а была %d", piece, whole);
			check(held(), "сервер кусок отобрал");
			input.pressKey(options -> options.keyUse);
			context.waitTicks(5);

			// мелкая издалека: прицел прошёл рядом, но она поймана
			boat.run("setblock 3 -50 60 gold_block", "tp @a 0 -52 14 0 0");
			context.waitTicks(2);
			context.runOnClient(client -> {
				client.player.getAbilities().flying = true;
				client.player.onUpdateAbilities();
			});
			boat.run("construct assemble 3 -50 60 3 -50 60");
			server.runOnServer(minecraft -> ServerConstructs.of(minecraft.overworld()).all().forEach(one -> ServerConstructs.of(minecraft.overworld()).pin(one, true)));
			context.waitTicks(10);
			boat.look(new Vec3(3.5, -48.7, 60.5));
			context.waitTicks(3);
			input.pressKey(options -> options.keyUse);
			context.waitTicks(3);
			check(held(), "мелкая издалека не поймана: игрок в %s, смотрит %s, конструкции %s", (Object) context.computeOnClient(client -> client.player.getEyePosition()),
					context.computeOnClient(client -> client.player.getLookAngle()), context.computeOnClient(client -> ClientConstructs.of(client.level).all().stream().map(one -> one.bounds() + " " + one.whole()).toList()));
			check(server.computeOnServer(minecraft -> held(minecraft).cells().size()) == 1, "поймана не она");
			context.takeScreenshot("carry-1-far");

			// под водой, за стеклом и сама пушка
			boat.run("fill -4 -53 17 4 -49 18 light_blue_stained_glass");
			boat.look(new Vec3(1.5, -50.2, 40));
			context.waitTicks(40);
			context.takeScreenshot("carry-2-glass");
			input.pressKey(options -> options.keyUse);
			context.waitTicks(3);
			check(!held(), "не отпустилась");

			// на плывущей и поворачивающей палубе ноша не отстаёт и поворачивается с ней вместе; парящий её мог бы и не коснуться
			context.runOnClient(client -> {
				client.player.getAbilities().flying = false;
				client.player.onUpdateAbilities();
			});
			boat.run("fill 20 -60 20 26 -60 26 oak_planks", "fill 22 -60 30 24 -60 32 spruce_planks", "construct assemble 22 -60 30 24 -60 32", "tp @a 23.5 -59 23.5 0 10", "construct assemble 20 -60 20 26 -60 26");
			context.waitTicks(20);
			boat.look(new Vec3(23.5, -59.2, 30.2));
			context.waitTicks(3);
			input.pressKey(options -> options.keyUse);
			context.waitTicks(3);
			check(held(), "с палубы не взялась");
			boat.look(new Vec3(23.5, -56, 30));
			for (int i = 0; i < 40; i++) {
				sail(new Vec3(0, 3, 0), Vec3.ZERO);
			}
			double lag = 0, twist = 0;
			for (int i = 0; i < 90; i++) {
				sail(new Vec3(5, 0, 0), new Vec3(0, 0.6, 0));
				if (i > 30) {
					lag = Math.max(lag, away());
					twist = Math.max(twist, server.computeOnServer(minecraft -> held(minecraft).frame().turnTo(deck(minecraft).frame().turn()).length()));
				}
				if (i == 60) {
					context.takeScreenshot("carry-3-sailing");
				}
			}
			check(lag < 0.25, "на плывущей палубе ноша отстаёт на %.2f блока", lag);
			check(twist < 0.05, "ноша повернулась от палубы на %.3f", twist);
			input.pressKey(options -> options.keyUse);

			// своя палуба: висит, пока он смотрит туда, где взялся, а отвёл взгляд — летит за ним вместе с хозяином
			context.runOnClient(client -> client.player.setXRot(60));
			for (int i = 0; i < 5; i++) {
				sail(Vec3.ZERO, Vec3.ZERO);
			}
			input.pressKey(options -> options.keyUse);
			context.waitTicks(15);
			Vec3 start = carpet("взялась");
			context.waitTicks(20);
			check(carpet("висит").distanceTo(start) < 0.1, "палуба под ногами уплывает");
			context.runOnClient(client -> client.player.setXRot(-10));
			context.waitTicks(30);
			Vec3 high = carpet("вверх");
			check(high.y > start.y + 3 && high.y < start.y + 40, "вверх поднялась на %.1f", high.y - start.y);
			context.takeScreenshot("carry-3-aboard");
			context.runOnClient(client -> {
				client.player.setYRot(client.player.getYRot() + 90);
				client.player.setXRot(30);
			});
			context.waitTicks(30);
			check(carpet("вбок").subtract(high).horizontalDistance() > 2, "за взглядом вбок не полетела");
			context.runOnClient(client -> client.player.setXRot(90));
			context.waitTicks(30);
			carpet("вниз");
			// стоит снова посмотреть на то место, за которое взялся, — и она замирает
			context.runOnClient(client -> {
				ClientConstruct held = GunView.get().held();
				Vec3 at = held.grip().at();
				client.player.lookAt(EntityAnchorArgument.Anchor.EYES, held.frame().out(at.x, at.y, at.z));
			});
			context.waitTicks(20);
			double left = server.computeOnServer(minecraft -> held(minecraft).velocity().length());
			check(left < 0.5, "не остановилась: %.2f блока в секунду", left);
			input.pressKey(options -> options.keyUse);
			context.waitTicks(2);
			int pinned = pinned().size();
			input.pressKey(options -> options.keyPickItem);
			context.waitTicks(3);
			check(pinned().size() == pinned + 1, "палуба под ногами не закрепилась");
			Vec3 deck = server.computeOnServer(minecraft -> deck(minecraft).bounds().getCenter());

			// сама пушка: в руке, в сумке и лежит
			boat.run("tp @a 0 -60 -10 180 0", "item replace entity @a hotbar.3 with dragonfly:gravity_gun", "summon item 0 -59 -13 {Item:{id:\"dragonfly:gravity_gun\"},PickupDelay:32767}",
					"setblock 1 -58 -14 stone", "summon item_frame 1 -58 -13 {Facing:3b,Item:{id:\"dragonfly:gravity_gun\"}}");
			context.waitTicks(15);
			context.takeScreenshot("carry-4-item");
			boat.run("tp @a %.1f %.1f %.1f facing %.1f %.1f %.1f".formatted(deck.x - 9, deck.y + 3, deck.z, deck.x, deck.y, deck.z).replace(',', '.'));
			context.waitTicks(20);
			save = game.getWorldSave();
			hung = pinned();
		}
		// закреплённые висят и после перезапуска
		try (TestSingleplayerContext game = save.open(); Hush ignored = new Hush(context, game.getServer())) {
			server = game.getServer();
			context.waitTicks(40);
			check(hung.size() >= 3 && pinned().equals(hung), "висели на %s, а теперь на %s", hung, pinned());
			check(context.computeOnClient(client -> ClientConstructs.of(client.level).all().stream().filter(ClientConstruct::pinned).count()) == hung.size(), "игрок не знает, что они закреплены");
			context.takeScreenshot("carry-5-again");
		}
		System.out.println("ГРАВИ-ПУШКА: все случаи пройдены");
	}

	/** Где сейчас своя палуба, за которую игрок держится, стоя на ней. Он с неё не соскальзывает и не подпрыгивает. */
	private Vec3 carpet(String step) {
		Vec3 at = server.computeOnServer(minecraft -> {
			ServerConstruct deck = deck(minecraft);
			check(deck != null && held(minecraft) == deck, "%s: держит %s, а стоит на %s", step, held(minecraft), deck);
			return deck.bounds().getCenter();
		});
		double gap = context.computeOnClient(client -> {
			ClientConstruct deck = ClientConstructs.of(client.level).all().stream().filter(one -> one == Ride.host(client.player)).findFirst().orElse(null);
			check(deck != null && client.player.onGround(), "%s: игрок не на палубе", step);
			return client.player.getY() - deck.bounds().maxY;
		});
		System.out.printf(Locale.ROOT, "ГРАВИ-ПУШКА: %s — палуба на %.2f %.2f %.2f, до неё от ног %.3f%n", step, at.x, at.y, at.z, gap);
		return at;
	}

	/** Десять тиков ведёт мышь. */
	private void move(int x, int y) {
		for (int i = 0; i < 10; i++) {
			input.moveCursor(x, y);
			context.waitTick();
		}
		context.waitTicks(2);
	}

	private static @Nullable ServerConstruct held(MinecraftServer server) {
		return ServerConstructs.of(server.overworld()).grips().held(server.getPlayerList().getPlayers().getFirst());
	}

	/** Палуба, на которой стоит игрок. */
	private static ServerConstruct deck(MinecraftServer server) {
		return (ServerConstruct) Ride.host(server.getPlayerList().getPlayers().getFirst());
	}

	private void sail(Vec3 velocity, Vec3 spin) {
		server.runOnServer(minecraft -> Deck.sail(deck(minecraft), velocity, spin));
		context.waitTick();
	}

	/** На какой высоте какая закреплена. */
	private Map<UUID, Double> pinned() {
		return server.computeOnServer(minecraft -> ServerConstructs.of(minecraft.overworld()).all().stream().filter(ServerConstruct::pinned).collect(Collectors.toMap(one -> one.uuid, one -> one.frame().y)));
	}

	private Quaterniond turn() {
		return on(raft -> new Quaterniond(raft.frame().turn()));
	}

	/** Держит ли игрок что-нибудь по мнению сервера. */
	private boolean held() {
		return server.computeOnServer(minecraft -> held(minecraft) != null);
	}

	private <T> T on(Function<ServerConstruct, T> what) {
		return server.computeOnServer(minecraft -> what.apply(Deck.of(minecraft.overworld())));
	}

	/** Как далеко взятая точка от луча взгляда, блоков. */
	private double away() {
		return context.computeOnClient(client -> {
			ClientConstruct held = GunView.get().held();
			Vec3 at = held.grip().at(), load = held.frame().out(at.x, at.y, at.z);
			return load.subtract(client.player.getEyePosition()).cross(client.player.getLookAngle()).length();
		});
	}

	/** Как далеко она от глаз, блоков. */
	private double reach() {
		return context.computeOnClient(client -> {
			ClientConstruct held = GunView.get().held();
			Vec3 at = held.grip().at();
			return held.frame().out(at.x, at.y, at.z).distanceTo(client.player.getEyePosition());
		});
	}

	private static double apart(Quaterniond a, Quaterniond b) {
		return 2 * Math.acos(Math.min(1, Math.abs(a.dot(b))));
	}
}
