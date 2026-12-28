package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.block.Materials;
import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.client.GunView;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.content.Contents;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.gametest.mixin.ServerGamePacketListenerImplAccessor;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.function.Function;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.TestInput;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * Настоящий выделенный сервер, и игрок заходит на него по сети. В одиночной игре пакеты не кодируются, за «полёт» не выгоняют, а слишком
 * быстрых не возвращают на место — здесь всё это есть. Сцена {@code lag} — то же, но каждый пакет в обе стороны идёт от трёх до пяти тиков:
 * это задержка в 300–500 мс.
 */
public class NetClientTest implements FabricClientGameTest {
	private static final Vec3 VELOCITY = new Vec3(8, 0, 6), SPIN = new Vec3(0, 0.3, 0);
	/** Стенд ждёт, пока дойдёт каждый пакет. Кто держит пакеты в пути, тот обязан ему это запретить. */
	private static final boolean FREE = System.getProperty("fabric.client.gametest.disableNetworkSynchronizer") != null;

	private ClientGameTestContext context;
	private TestServerContext server;
	private TestInput input;
	private Boat boat;
	private Deck deck;
	private Wire wire;
	/** Столько тиков уходит на вопрос и ответ. */
	private int echo;
	private final List<String> told = new ArrayList<>();

	@Override
	public void runTest(ClientGameTestContext context) {
		this.context = context;
		input = context.getInput();
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			if (wire != null) {
				wire.tick();
			}
		});
		if (Chosen.has("net")) {
			play(false);
		}
		if (Chosen.has("lag") && FREE) {
			play(true);
		}
	}

	private void play(boolean late) {
		wire = Wire.stretched = new Wire();
		echo = late ? 14 : 3;
		try (TestDedicatedServerContext game = context.worldBuilder().createServer(home())) {
			server = game;
			boat = new Boat(context, server);
			deck = new Deck(context, server);
			List<Materials.Sheet> ours = Materials.sheets();
			Vec3 place;
			try (TestServerConnection link = game.connect(); Hush ignored = new Hush(context, server)) {
				if (late) {
					wire.lag(3, 2);
				}
				boat.run("gamerule minecraft:advance_time false", "gamerule minecraft:natural_health_regeneration false", "gamerule minecraft:spawn_mobs false", "time set 6000", "weather clear");
				context.waitTicks(20);
				// у сервера и игрока здесь одна память, но список у игрока уже свой: он пришёл по сети
				check(Materials.sheets() != ours && Materials.sheets().equals(ours), "материалы сервера до игрока не дошли");
				glue();
				gun();
				wave();
				struck();
				aboard(link);
				place = sole();
				if (late) {
					wire.lag(0, 0);
					context.waitTicks(10);
				}
			}
			back(game, place, late);
		} finally {
			Wire.stretched = null;
			wire.lag(0, 0);
		}
		Set<String> must = Set.of("appear", "lift", "motion", "wave", "land", "vanish", "glue", "unglue", "grip", "gun", "ride", "stand", "blow", "materials");
		check(wire.passed.keySet().containsAll(must), "по сети прошло только %s", wire.passed);
		System.out.println("СЕТЬ: " + (late ? "с задержкой: " : "") + String.join("; ", told) + "; пакеты " + wire.passed);
		told.clear();
	}

	/** Сервер живёт только на этой машине, на свободном порту: на обычном может стоять чужой. */
	private static Properties home() {
		Properties home = new Properties();
		try (ServerSocket free = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			home.setProperty("server-port", Integer.toString(free.getLocalPort()));
			Files.writeString(Path.of("eula.txt"), "eula=true");
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		home.setProperty("server-ip", "127.0.0.1");
		home.setProperty("view-distance", "7");
		return home;
	}

	/** Клей: его видно, а удар его снимает. */
	private void glue() {
		boat.run("gamemode creative @a", "fill -3 -60 9 -1 -59 10 stone", "item replace entity @a weapon.mainhand with dragonfly:glue", "tp @a -2 -57 13");
		context.waitTicks(10 + echo);
		boat.glue(-3, -60, 9, -1, -59, 10);
		context.waitTicks(5 + echo);
		boat.look(new Vec3(-2, -59.5, 10.9));
		context.waitTicks(5);
		context.takeScreenshot("net-0-glue");
		input.pressKey(options -> options.keyAttack);
		context.waitTicks(3 + echo);
		check(boat.areas() == 0, "удар не снял клей");
		boat.run("fill -3 -60 9 -1 -59 10 air");
	}

	/** Грави-пушка: взять с земли, поднять, бросить. */
	private void gun() {
		boat.run("item replace entity @a weapon.mainhand with dragonfly:gravity_gun", "fill 0 -60 8 2 -60 10 spruce_planks", "tp @a 1.5 -60 2.5 0 10", "construct assemble 0 -60 8 2 -60 10");
		context.waitTicks(15 + echo);
		boat.look(new Vec3(1.5, -59.5, 8.1));
		context.waitTicks(3);
		input.pressKey(options -> options.keyUse);
		context.waitTicks(3 + echo);
		check(context.computeOnClient(client -> GunView.get().held() != null), "пушка не взяла");
		boat.look(new Vec3(1.5, -54, 8));
		context.waitTicks(40 + echo);
		double high = ship(raft -> raft.bounds().getCenter().y);
		check(high > -56, "ноша не поднялась: %.1f", high);
		context.takeScreenshot("net-1-gun");
		input.pressKey(options -> options.keyAttack);
		context.waitTicks(4 + echo);
		check(context.computeOnClient(client -> GunView.get().held() == null) && ship(raft -> raft.velocity().length()) > 5, "ноша не бросилась");
		clear();
		told.add("пушка поднимает и бросает");
	}

	/** Домик с килем поднимается волной и так же садится. */
	private void wave() {
		boat.run("item replace entity @a weapon.mainhand with air", "tp @a 3 -57 14 180 20");
		boat.cabin();
		context.waitTicks(5 + echo);
		BlockPos keel = new BlockPos(3, -59, 2);
		boat.press(Contents.KEEL, keel);
		int up = until("волна вверх", () -> boat.wave() > 0);
		context.takeScreenshot("net-2-wave");
		until("конец волны", () -> boat.wave() == 0);
		boat.press(Contents.KEEL, keel);
		until("посадка", () -> boat.wave() == -1);
		context.waitTicks(3);
		check(server.computeOnServer(minecraft -> minecraft.overworld().getBlockState(keel).is(Contents.KEEL)), "домик не вернулся на место");
		told.add("волна пошла через %d тиков".formatted(up));
	}

	/** Стена на скорости 20 блоков/с сбивает игрока: удар видит он, а ранит сервер. */
	private void struck() {
		boat.run("gamemode survival @a", "fill -10 -61 -20 40 -61 -10 obsidian", "fill -4 -60 -17 -4 -58 -13 obsidian", "tp @a 16.5 -60 -14.5 90 0", "construct assemble -4 -60 -17 -4 -58 -13");
		until("стена", () -> context.computeOnClient(client -> !ClientConstructs.of(client.level).isEmpty()));
		until("игрок на месте", () -> server.computeOnServer(minecraft -> link(minecraft).dragonfly$awaits() == null));
		context.waitTicks(5);
		int moved = teleports();
		double from = context.computeOnClient(client -> client.player.getX());
		int[] t = {0};
		wire.blows.clear();
		until("удар", () -> {
			deck.steer(new Vec3(Math.min(++t[0] * 2, 20.7), 0, 0), Vec3.ZERO);
			return context.computeOnClient(client -> client.player.getX()) > from + 0.01;
		});
		deck.steer(Vec3.ZERO, Vec3.ZERO, 30 + echo);
		float lost = 20 - server.computeOnServer(minecraft -> guest(minecraft.overworld()).getHealth());
		check(lost == 6, "стена отняла %.1f, а должна 6; клиент сказал об ударах на %s блоков/с", lost,
				wire.blows.stream().map(blow -> "%.2f".formatted(blow.closing() * 20)).toList());
		check(teleports() == moved, "сбитого стеной сервер переставлял %d раз", teleports() - moved);
		check(apart(false) < 0.05, "сбитый стоит у себя и на сервере в %.2f блока друг от друга", apart(false));
		clear();
		told.add("стена отняла %.0f".formatted(lost));
	}

	/** Всё, что делают на палубе, — на плывущей и поворачивающей, без права летать. */
	private void aboard(TestServerConnection link) {
		boat.run("effect give @a minecraft:instant_health 1 10", "tp @a 8 90 3", "fill 0 80 0 16 80 6 oak_planks", "fill 0 81 0 0 83 6 spruce_planks", "setblock 9 80 3 gold_block", "setblock 8 81 5 barrel[facing=up]",
				"tp @a 3.5 81 3.5 -90 25");
		context.waitTicks(30 + echo);
		link.getClientWorld().waitForChunksRender();
		boat.run("construct assemble 0 80 0 16 83 6");
		until("палуба", () -> context.computeOnClient(client -> !ClientConstructs.of(client.level).isEmpty()));
		for (int i = 0; i < 25 + echo; i++) {
			deck.sail(VELOCITY, SPIN);
		}
		stands("стоит", VELOCITY, 120);
		context.takeScreenshot("net-3-aboard");
		waits(false);
		waits(true);

		Vec3 from = sole();
		int moved = teleports();
		input.holdKey(options -> options.keyUp);
		sail(12);
		input.releaseKey(options -> options.keyUp);
		sail(12 + echo);
		double walked = sole().distanceTo(from);
		check(walked > 2 && walked < 4, "прошёл %.2f блока", walked);
		input.holdKeyFor(options -> options.keyJump, 2);
		sail(25 + echo);
		check(apart(true) < 0.05, "после ходьбы игрок у себя и на сервере в %.3f блока друг от друга", apart(true));

		// поставить блок, сломать его рукой и открыть бочку — всё на ходу
		BlockPos spot = find(Blocks.GOLD_BLOCK).above(), barrel = find(Blocks.BARREL);
		boat.run("item replace entity @a weapon.mainhand with cobweb 2");
		sail(3 + echo);
		aim(spot, -0.5);
		input.pressKey(options -> options.keyUse);
		sail(3 + echo);
		check(at(spot) == Blocks.COBWEB && context.computeOnClient(client -> client.level.getBlockState(spot).is(Blocks.COBWEB)), "на палубе не поставился блок: там %s", at(spot));
		boat.run("item replace entity @a weapon.mainhand with iron_sword");
		sail(3 + echo);
		input.holdKey(options -> options.keyAttack);
		int broken = until("паутина сломана", () -> {
			aim(spot, 0);
			sail(1);
			return at(spot) == Blocks.AIR;
		});
		input.releaseKey(options -> options.keyAttack);
		sail(5 + echo);
		check(context.computeOnClient(client -> client.level.getBlockState(spot).isAir()), "у игрока сломанный блок вернулся");
		check(server.computeOnServer(minecraft -> minecraft.overworld().getEntitiesOfClass(ItemEntity.class, Deck.of(minecraft.overworld()).bounds().inflate(1)).stream().allMatch(item -> Ride.host(item) == Deck.of(minecraft.overworld()))),
				"вещь с палубы не едет вместе с ней");

		aim(barrel, 0.5);
		input.pressKey(options -> options.keyUse);
		sail(3 + echo);
		check(context.computeOnClient(client -> client.screen instanceof ContainerScreen), "бочка не открылась");
		context.takeScreenshot("net-4-barrel");
		sail(40);
		check(context.computeOnClient(client -> client.screen instanceof ContainerScreen), "бочка закрылась сама");
		context.runOnClient(client -> client.player.closeContainer());
		sail(3 + echo);
		check(teleports() == moved, "на палубе сервер переставлял игрока %d раз", teleports() - moved);
		told.add("прошёл %.1f, сломал за %d".formatted(walked, broken));

		Vec3 fast = VELOCITY.scale(3);
		for (int i = 0; i < 30 + echo; i++) {
			deck.sail(fast, SPIN);
		}
		stands("на 30 блоках/с", fast, 60);
		for (int i = 0; i < 30 + echo; i++) {
			deck.sail(VELOCITY, SPIN);
		}
	}

	/** Мир впереди не успел загрузиться: корабль на несколько тиков замер и идёт дальше. Кто на нём, остаётся на месте, даже если подпрыгнул. */
	private void waits(boolean jumps) {
		Vec3 place = sole();
		if (jumps) {
			input.holdKeyFor(options -> options.keyJump, 2);
		}
		sail(2);
		hold(true);
		sail(3);
		hold(false);
		sail(20 + echo);
		double slid = sole().distanceTo(place);
		// прыгнувшего держит не палуба: пока весть о задержке идёт, он успевает улететь на десятую долю тика
		check(slid < (jumps ? 0.1 : 0.01), "корабль ждал мира, и %s съехал на %.3f", jumps ? "прыгнувший" : "стоящий", slid);
	}

	private void hold(boolean still) {
		server.runOnServer(minecraft -> ServerConstructs.of(minecraft.overworld()).orders().hold(Deck.of(minecraft.overworld()).id, still));
	}

	/** Вышел на плывущем корабле и вернулся: корабль за это время ушёл, а он на том же месте палубы. */
	private void back(TestDedicatedServerContext game, Vec3 place, boolean late) {
		boat.run("tick unfreeze");
		for (int i = 0; i < 40; i++) {
			server.runOnServer(minecraft -> ServerConstructs.of(minecraft.overworld()).all().forEach(ship -> Deck.sail(ship, VELOCITY, SPIN)));
			context.waitTick();
		}
		try (TestServerConnection ignoredLink = game.connect(); Hush ignored = new Hush(context, server)) {
			if (late) {
				wire.lag(3, 2);
			}
			until("корабль после входа", () -> context.computeOnClient(client -> !ClientConstructs.of(client.level).isEmpty()));
			sail(20 + echo);
			double slid = sole().distanceTo(place);
			check(slid < 0.05, "вернулся на %.2f блока в стороне", slid);
			stands("после входа", VELOCITY, 100);
			// пока мир рисуется, корабль плывёт дальше: брошенный, он упал бы и разбил бы игрока
			until("мир нарисован", () -> {
				sail(1);
				return context.computeOnClient(Drawn::now);
			});
			context.takeScreenshot("net-5-back");

			// перезагрузка датапаков: материалы приходят снова, а корабль этого не замечает
			List<Materials.Sheet> before = Materials.sheets();
			boat.run("reload");
			int read = until("материалы после /reload", () -> {
				sail(1);
				return Materials.sheets() != before;
			});
			sail(20 + echo);
			check(Materials.sheets().equals(before), "после /reload материалы другие");
			told.add("после /reload материалы пришли за %d".formatted(read));
			stands("после /reload", VELOCITY, 30);
			if (late) {
				wire.lag(0, 0);
				context.waitTicks(10);
			}
		}
	}

	/** Стоит на палубе и ничего не делает: не съезжает, никто его не переставляет, и у сервера он там же. */
	private void stands(String name, Vec3 velocity, int ticks) {
		int moved = teleports();
		Vec3 place = sole();
		double slid = 0;
		for (int i = 0; i < ticks; i++) {
			deck.sail(velocity, SPIN);
			slid = Math.max(slid, sole().distanceTo(place));
		}
		String what = String.format(Locale.ROOT, "%s — съехал на %.4f, с сервером расходится на %.4f", name, slid, apart(true));
		check(slid < 0.02 && apart(true) < 0.02, "%s", what);
		check(teleports() == moved, "%s, и сервер переставлял его %d раз", what, teleports() - moved);
		told.add(what);
	}

	private void sail(int ticks) {
		for (int i = 0; i < ticks; i++) {
			deck.sail(VELOCITY, SPIN);
		}
	}

	private int until(String what, java.util.function.BooleanSupplier done) {
		for (int t = 0; t < 200; t++) {
			if (done.getAsBoolean()) {
				return t;
			}
			context.waitTick();
		}
		throw new AssertionError("так и не дождались: " + what);
	}

	/** Место игрока на палубе, каким его видит он сам. */
	private Vec3 sole() {
		return context.computeOnClient(client -> {
			LocalPlayer player = client.player;
			ClientConstruct ship = Deck.of(client);
			check(Ride.of(player) != null && Ride.of(player).host() == ship.id, "игрок не на палубе, а в %s, палуба %s", player.position(), ship.bounds());
			return Deck.sole(ship, player);
		});
	}

	/** Как далеко друг от друга игрок у себя и он же на сервере: на палубе мерить по палубе, она у них в разных местах. */
	private double apart(boolean aboard) {
		Vec3 here = aboard ? sole() : context.computeOnClient(client -> client.player.position());
		Vec3 there = server.computeOnServer(minecraft -> aboard ? Deck.sole(Deck.of(minecraft.overworld()), guest(minecraft.overworld())) : guest(minecraft.overworld()).position());
		return here.distanceTo(there);
	}

	private int teleports() {
		return server.computeOnServer(minecraft -> link(minecraft).dragonfly$teleports());
	}

	private static ServerGamePacketListenerImplAccessor link(MinecraftServer minecraft) {
		return (ServerGamePacketListenerImplAccessor) guest(minecraft.overworld()).connection;
	}

	private static ServerPlayer guest(ServerLevel level) {
		return level.players().getFirst();
	}

	private <T> T ship(Function<ServerConstruct, T> what) {
		return server.computeOnServer(minecraft -> what.apply(Deck.of(minecraft.overworld())));
	}

	private BlockPos find(Block block) {
		return ship(one -> BlockPos.of(one.cells().longStream().filter(cell -> one.level().getBlockState(BlockPos.of(cell)).is(block)).findFirst().orElseThrow()));
	}

	private Block at(BlockPos yard) {
		return server.computeOnServer(minecraft -> minecraft.overworld().getBlockState(yard).getBlock());
	}

	/** Смотреть на середину клетки корабля, где бы он ни был; {@code up} — на столько выше неё. */
	private void aim(BlockPos yard, double up) {
		context.runOnClient(client -> client.player.lookAt(EntityAnchorArgument.Anchor.EYES, Deck.of(client).toWorld(Vec3.atCenterOf(yard).add(0, up, 0))));
	}

	private void clear() {
		server.runOnServer(minecraft -> List.copyOf(ServerConstructs.of(minecraft.overworld()).all()).forEach(ship -> ServerConstructs.of(minecraft.overworld()).discard(ship)));
		until("пустой мир", () -> context.computeOnClient(client -> ClientConstructs.of(client.level).isEmpty()));
	}
}
