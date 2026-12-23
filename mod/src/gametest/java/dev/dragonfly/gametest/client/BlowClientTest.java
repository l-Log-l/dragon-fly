package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.gametest.mixin.ServerGamePacketListenerImplAccessor;
import java.util.List;
import java.util.function.IntFunction;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** Удары глазами игрока: стена сбивает его на земле и в лодке, рывок срывает с палубы, а падение палубы для него — падение. */
public class BlowClientTest implements FabricClientGameTest {
	private static final int FLOOR = 100;

	private ClientGameTestContext context;
	private TestServerContext server;
	private Deck deck;

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("blow")) {
			return;
		}
		this.context = context;
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			server = game.getServer();
			deck = new Deck(context, server);
			server.runCommand("gamerule minecraft:advance_time false");
			server.runCommand("gamerule minecraft:natural_health_regeneration false");
			server.runCommand("time set 6000");
			server.runCommand("weather clear");
			server.runCommand("gamemode survival @a");
			server.runCommand("tp @a 8 110 5");
			context.waitTicks(10);
			server.runCommand("fill -8 100 -4 60 100 14 obsidian");

			String wall = rammed(false), boat = rammed(true), jolt = jolted(), fall = fallen();
			System.out.printf("УДАРЫ: стена — %s; в лодке — %s; рывок — %s; падение с палубой — %s%n", wall, boat, jolt, fall);
		}
	}

	/** Стена идёт на игрока со скоростью чуть больше 20 блоков/с: пол её притормаживает. */
	private String rammed(boolean boat) {
		String name = boat ? "в лодке" : "стена";
		ready(20.5, FLOOR + 1);
		if (boat) {
			server.runCommand("execute as @p at @s run summon oak_boat ~ ~ ~");
			context.waitTicks(5);
			server.runCommand("execute as @p run ride @s mount @e[type=oak_boat,limit=1]");
			context.waitTicks(10);
		}
		server.runCommand("fill 6 101 3 6 103 7 obsidian");
		assemble("6 101 3 6 103 7");
		int teleports = teleports();
		Vec3 from = feet();
		double[] fastest = {0};
		int hit = until(name, t -> new Vec3(Math.min(t * 2, 20.7), 0, 0), 60, () -> feet().x > from.x + 0.01);
		context.takeScreenshot("blow-" + (boat ? "boat" : "wall") + "-1");
		Vec3 last = feet();
		StringBuilder trace = new StringBuilder();
		for (int t = 0; t < 30; t++) {
			deck.steer(Vec3.ZERO, Vec3.ZERO);
			fastest[0] = Math.max(fastest[0], feet().x - last.x);
			trace.append("\n").append(t).append(": ").append(feet().subtract(last)).append(' ').append(state());
			if (t == 3) {
				// снимок занимает лишний тик
				context.takeScreenshot("blow-" + (boat ? "boat" : "wall") + "-2");
			}
			last = feet();
		}
		float lost = 20 - health();
		check(lost == 3, "%s: потерял %.1f, а должен 3", name, lost);
		check(fastest[0] > 0.8 && fastest[0] < 1.3, "%s: летел со скоростью %.2f блока за тик%s", name, fastest[0], trace);
		check(teleports() == teleports, "%s: сервер переставлял игрока %d раз", name, teleports() - teleports);
		together(name);
		if (boat) {
			server.runCommand("ride @p dismount");
			server.runCommand("kill @e[type=oak_boat]");
		}
		clear();
		return "на %d тике, потерял %.0f, улетел на %.1f".formatted(hit, lost, last.x - from.x);
	}

	/** Палуба, на которой он стоит, плавно разгоняется и врезается: стоит она, а летит он. */
	private String jolted() {
		server.runCommand("fill 0 104 0 16 104 10 spruce_planks");
		ready(4.5, 105);
		assemble("0 104 0 16 104 10");
		int teleports = teleports();
		for (int t = 0; t < 16; t++) {
			deck.steer(new Vec3(t, 0, 0), Vec3.ZERO);
			check(rides(), "рывок: на плавном разгоне сорвался на тике %d", t);
		}
		Vec3 from = local();
		deck.steer(Vec3.ZERO, Vec3.ZERO, 3);
		context.takeScreenshot("blow-jolt");
		check(!rides(), "рывок не сорвал игрока с палубы");
		deck.steer(Vec3.ZERO, Vec3.ZERO, 30);
		double slid = local().subtract(from).horizontalDistance();
		check(slid > 3, "рывок: пролетел по палубе всего %.2f", slid);
		check(health() == 20, "рывок: потерял %.1f", 20 - health());
		check(teleports() == teleports, "рывок: сервер переставлял игрока %d раз", teleports() - teleports);
		together("рывок");
		clear();
		return "пролетел %.1f".formatted(slid);
	}

	/** Палуба падает на обсидиан со скоростью 20 блоков/с. */
	private String fallen() {
		server.runCommand("fill 4 120 1 12 120 9 obsidian");
		ready(8.5, 121);
		assemble("4 120 1 12 120 9");
		int teleports = teleports();
		until("падение", t -> new Vec3(0, -Math.min(t * 2, 20), 0), 60, () -> server.computeOnServer(minecraft -> Deck.of(minecraft.overworld()).bounds().minY < FLOOR + 2.1));
		check(rides() && health() == 20, "падение: не на палубе или уже ранен");
		for (int t = 0; t < 10; t++) {
			context.waitTick();
		}
		float lost = 20 - health();
		check(lost == 3, "падение: потерял %.1f, а должен 3", lost);
		check(teleports() == teleports, "падение: сервер переставлял игрока %d раз", teleports() - teleports);
		clear();
		return "потерял %.0f".formatted(lost);
	}

	private void ready(double x, int y) {
		server.runCommand("effect give @a minecraft:instant_health 1 10");
		server.runCommand("tp @a %s %d 5.5 90 10".formatted(x, y));
		context.waitTicks(25);
		check(health() == 20, "не вылечился: %.1f", health());
	}

	private void assemble(String box) {
		server.runCommand("construct assemble " + box);
		context.waitFor(client -> !ClientConstructs.of(client.level).isEmpty());
		deck.steer(Vec3.ZERO, Vec3.ZERO, 5);
	}

	/** Ведёт палубу, пока чего-нибудь не случится; возвращает, на каком тике. */
	private int until(String name, IntFunction<Vec3> velocity, int ticks, java.util.function.BooleanSupplier happened) {
		for (int t = 0; t < ticks; t++) {
			deck.steer(velocity.apply(t), Vec3.ZERO);
			if (happened.getAsBoolean()) {
				return t;
			}
		}
		throw new AssertionError(name + ": за " + ticks + " тиков ничего не случилось");
	}

	/** Сервер и клиент согласны, где игрок. */
	private void together(String name) {
		deck.steer(Vec3.ZERO, Vec3.ZERO, 10);
		Vec3 there = server.computeOnServer(minecraft -> minecraft.getPlayerList().getPlayers().getFirst().getRootVehicle().position());
		check(there.distanceTo(feet()) < 0.05, "%s: на сервере игрок в %s, а у себя в %s", name, there, feet());
	}

	private void clear() {
		server.runOnServer(minecraft -> List.copyOf(ServerConstructs.of(minecraft.overworld()).all()).forEach(construct -> {
			for (BlockPos pos : BlockPos.betweenClosed(construct.zero.offset(-10, -4, -10), construct.zero.offset(10, 4, 10))) {
				minecraft.overworld().removeBlock(pos, false);
			}
		}));
		context.waitFor(client -> ClientConstructs.of(client.level).isEmpty());
	}

	private boolean rides() {
		return context.computeOnClient(client -> Ride.host(client.player) != null);
	}

	private Vec3 local() {
		return context.computeOnClient(client -> Deck.of(client).frame().in(client.player.getX(), client.player.getY(), client.player.getZ()));
	}

	private Vec3 feet() {
		return context.computeOnClient(client -> {
			Entity entity = client.player.getRootVehicle();
			return entity.position();
		});
	}

	private String state() {
		return context.computeOnClient(client -> {
			Entity entity = client.player.getRootVehicle();
			return "своя %s, несёт %s, на земле %s".formatted(entity.getDeltaMovement(), Ride.of(entity) == null ? "—" : Ride.of(entity).drift(), entity.onGround());
		});
	}

	private float health() {
		return server.computeOnServer(minecraft -> minecraft.getPlayerList().getPlayers().getFirst().getHealth());
	}

	private int teleports() {
		return server.computeOnServer(minecraft -> ((ServerGamePacketListenerImplAccessor) minecraft.getPlayerList().getPlayers().getFirst().connection).dragonfly$teleports());
	}
}
