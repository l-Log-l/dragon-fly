package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import com.mojang.serialization.Codec;
import dev.dragonfly.api.ConstructData;
import dev.dragonfly.api.device.Devices;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.engine.protocol.Pose;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.yard.Yard;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Мир закрывают прямо в полёте и открывают снова: корабль там же, на нём все, кто был, а игрок стоит — или сидит в лодке — на том же месте. */
public class SaveClientTest implements FabricClientGameTest {
	private static final Vec3 VELOCITY = new Vec3(3, 1, 1), SPIN = new Vec3(0.05, 0.6, 0);

	/**
	 * Каким корабль и всё на нём видит сервер в конце тика.
	 *
	 * @param crew где на корабле стоят существа каждого рода; одного рода — по одному
	 * @param heading куда игрок смотрит по палубе
	 */
	private record State(Pose pose, Vec3 velocity, Map<String, Vec3> crew, @Nullable Vec3 heading, float health) {
		static @Nullable State of(MinecraftServer server) {
			ServerConstruct ship = ServerConstructs.of(server.overworld()).all().stream().filter(ServerConstruct::embodied).findFirst().orElse(null);
			if (ship == null) {
				return null;
			}
			Map<String, Vec3> crew = new TreeMap<>();
			for (Entity entity : server.overworld().getAllEntities()) {
				String kind = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath();
				Entity rides = entity.getRootVehicle();
				if (kind.equals("item_frame") || Ride.host(rides) == ship) {
					Vec3 at = Yard.contains(entity.getX()) ? entity.position().subtract(Vec3.atLowerCornerOf(ship.zero)) : place(ship, rides);
					check(crew.put(kind, at) == null, "%s: таких двое", kind);
				} else {
					check(!KINDS.contains(kind), "%s: не на корабле, а в %s", kind, entity.position());
				}
			}
			ServerPlayer player = server.getPlayerList().getPlayers().isEmpty() ? null : server.getPlayerList().getPlayers().getFirst();
			return new State(ship.frame().pose(), ship.velocity(), crew, player == null ? null : bearing(ship, player), player == null ? 20 : player.getHealth());
		}
	}

	private static final List<String> KINDS = List.of("chicken", "item", "item_frame", "oak_boat", "pig");
	/** Что записал на корабле чужой мод: одно он показывает игрокам, другое — нет. */
	private static final ConstructData<String> PAINT = ConstructData.create(Identifier.fromNamespaceAndPath("dragonfly-test", "paint"), Codec.STRING, "без краски").shown(ByteBufCodecs.STRING_UTF8),
			SECRET = ConstructData.create(Identifier.fromNamespaceAndPath("dragonfly-test", "secret"), Codec.STRING, "без тайны");

	/** Пишется в потоке сервера; {@code null} — сейчас не пишется. */
	private static volatile @Nullable List<State> log;
	private static volatile @Nullable AssertionError failure;
	/** Ожил ли игрок у себя, ещё ни на чём не сидя. */
	private static volatile boolean alone;

	private static Vec3 place(Construct ship, Entity entity) {
		return Deck.sole(ship, entity);
	}

	/** Что записанное на корабле видит игрок. */
	private static String told(ClientGameTestContext context) {
		context.waitFor(client -> !dev.dragonfly.api.Construct.all(client.level).isEmpty());
		return context.computeOnClient(client -> {
			var ship = dev.dragonfly.api.Construct.all(client.level).getFirst();
			return ship.get(PAINT) + ", " + ship.get(SECRET);
		});
	}

	/** Шар на борту описан датапаком: сервер знает от движка, с какой силой он тянет, а игрок — от сервера. */
	private static void balloon(ClientGameTestContext context, TestServerContext server, String name) {
		BlockPos[] anchor = {null};
		context.waitTicks(3);
		double told = server.computeOnServer(minecraft -> {
			dev.dragonfly.api.Construct.all(minecraft.overworld()).getFirst().forEachBlock((pos, state) -> anchor[0] = state.is(Blocks.RESPAWN_ANCHOR) ? pos : anchor[0]);
			return Devices.force(minecraft.overworld(), anchor[0]);
		});
		check(Math.abs(told / (750 * 9.81) - 1) < 0.07, "%s: шар на 750 кг тянет с силой %.0f Н", name, told);
		context.waitFor(client -> Devices.force(client.level, anchor[0]) == told);
	}

	private static Vec3 bearing(Construct ship, Entity entity) {
		return ship.frame().turnIn(entity.getLookAngle()).multiply(1, 0, 1).normalize();
	}

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("save")) {
			return;
		}
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			List<State> states = log;
			if (states != null && failure == null) {
				try {
					State now = State.of(server);
					if (now != null) {
						states.add(now);
					}
				} catch (AssertionError wrong) {
					failure = wrong;
				}
			}
		});
		ClientTickEvents.END_CLIENT_TICK.register(client -> alone |= client.player != null && client.player.connection.hasClientLoaded() && !client.player.isPassenger());
		System.out.printf("СОХРАНЕНИЕ: на палубе — %s; в лодке — %s%n", restart(context, false), restart(context, true));
	}

	private static String restart(ClientGameTestContext context, boolean boating) {
		String name = boating ? "в лодке" : "на палубе";
		TestWorldSave save;
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			TestServerContext server = game.getServer();
			for (String command : List.of("gamerule minecraft:advance_time false", "time set 6000", "weather clear", "gamemode survival @a", "tp @a 4.5 121 6.5 200 15",
					"fill 0 118 0 8 118 8 oak_planks", "fill 0 119 0 8 119 0 oak_fence", "setblock 1 119 1 chest{Items:[{Slot:4b,id:diamond,count:7}]}", "setblock 7 119 1 lantern",
					"setblock 1 119 7 spruce_log", "setblock 4 119 7 respawn_anchor[charges=1]")) {
				server.runCommand(command);
			}
			context.waitTicks(5);
			for (String command : List.of("summon item_frame 1 120 7 {Facing:1b,Item:{id:clock}}", "summon pig 2.5 119 4.5 {NoAI:1b,Rotation:[40f,0f]}", "summon item 6.5 119.2 2.5 {Item:{id:emerald,count:3}}")) {
				server.runCommand(command);
			}
			if (boating) {
				server.runCommand("summon oak_boat 4.5 119 5.5 {Rotation:[200f,0f],Passengers:[{id:chicken}]}");
				server.runCommand("ride @p mount @e[type=oak_boat,limit=1]");
			}
			context.waitTicks(20);
			server.runCommand("construct assemble 0 118 0 8 119 8");
			context.waitFor(client -> !ClientConstructs.of(client.level).isEmpty());
			check(told(context).equals("без краски, без тайны"), "%s: до всего игроку видно %s", name, told(context));
			server.runOnServer(minecraft -> {
				var ship = dev.dragonfly.api.Construct.all(minecraft.overworld()).getFirst();
				ship.set(PAINT, "лазурь");
				ship.set(SECRET, "клад");
			});
			context.waitTicks(3);
			check(told(context).equals("лазурь, без тайны"), "%s: записанное дошло до игрока как %s", name, told(context));
			balloon(context, server, name);
			Deck deck = new Deck(context, server);
			for (int t = 0; t < 50; t++) {
				deck.sail(VELOCITY, SPIN);
			}
			context.takeScreenshot("save-" + (boating ? "boat" : "deck") + "-before");
			failure = null;
			log = new ArrayList<>();
			deck.sail(VELOCITY, SPIN);
			save = game.getWorldSave();
		}
		check(failure == null, "%s: до выхода: %s", name, failure);
		// игрок выходит раньше, чем останавливается сервер
		State left = log.stream().filter(state -> state.heading != null).reduce((a, b) -> b).orElseThrow(), stopped = log.getLast();
		check(left.crew.size() == (boating ? 6 : 4), "%s: до выхода на корабле только %s", name, left.crew.keySet());

		log = new ArrayList<>();
		alone = false;
		try (TestSingleplayerContext game = save.open(); Hush ignored = new Hush(context, game.getServer())) {
			// первый кадр после экрана загрузки
			context.takeScreenshot("save-" + (boating ? "boat" : "deck") + "-after");
			Vec3 entered = context.computeOnClient(client -> {
				Construct ship = Ride.host(client.player);
				return ship == null ? null : place(ship, client.player.getRootVehicle());
			});
			check(entered != null, "%s: у себя игрок вошёл не на корабль", name);
			check(told(context).equals("лазурь, без тайны"), "%s: после входа игроку видно %s", name, told(context));
			String kept = game.getServer().computeOnServer(minecraft -> dev.dragonfly.api.Construct.all(minecraft.overworld()).getFirst().get(SECRET));
			check(kept.equals("клад"), "%s: на сервере от записанного осталось %s", name, kept);
			check(alone != boating, "%s: у себя игрок ожил раньше, чем под ним оказалась лодка", name);
			balloon(context, game.getServer(), name + ", после входа");
			Deck deck = new Deck(context, game.getServer());
			for (int t = 0; t < 40; t++) {
				deck.sail(VELOCITY, SPIN);
			}
			List<State> states = List.copyOf(log);
			log = null;
			check(failure == null, "%s: после входа: %s", name, failure);
			State first = states.getFirst(), last = states.getLast();
			check(first.pose.equals(stopped.pose), "%s: корабль стоял %s, а поднялся %s", name, stopped.pose, first.pose);
			check(first.velocity.distanceTo(stopped.velocity) < 1e-4, "%s: скорость была %s, а стала %s", name, stopped.velocity, first.velocity);
			State joined = states.stream().filter(state -> state.heading != null).findFirst().orElseThrow();
			double worst = 0;
			for (State state : List.of(joined, last)) {
				check(state.crew.keySet().equals(left.crew.keySet()), "%s: на корабле были %s, а теперь %s", name, left.crew.keySet(), state.crew.keySet());
				for (Map.Entry<String, Vec3> one : left.crew.entrySet()) {
					double moved = state.crew.get(one.getKey()).distanceTo(one.getValue());
					worst = Math.max(worst, moved);
					check(moved < 0.05, "%s: %s сдвинулся на %.3f", name, one.getKey(), moved);
				}
				check(state.heading.distanceTo(left.heading) < 0.06, "%s: игрок смотрел %s, а смотрит %s", name, left.heading, state.heading);
				check(state.health == 20, "%s: здоровья осталось %.1f", name, state.health);
			}
			check(entered.distanceTo(left.crew.get("player")) < 0.05, "%s: у себя игрок вошёл в %s, а был в %s", name, entered, left.crew.get("player"));
			context.takeScreenshot("save-" + (boating ? "boat" : "deck") + "-later");
			// время стоит, шагов физики нет, а угла палубы не стало: весить корабль и у сервера, и у игрока должен меньше, под конец это сверят
			game.getServer().runCommand("tick freeze");
			game.getServer().runOnServer(minecraft -> {
				BlockPos[] corner = {null};
				dev.dragonfly.api.Construct.all(minecraft.overworld()).getFirst().forEachBlock((pos, state) -> corner[0] = state.is(Blocks.OAK_PLANKS) ? pos.immutable() : corner[0]);
				check(minecraft.overworld().removeBlock(corner[0], false), "%s: доски в палубе не нашлось", name);
			});
			return "вошёл через %d тиков, сдвиг не больше %.4f".formatted(states.indexOf(joined), worst);
		}
	}
}
