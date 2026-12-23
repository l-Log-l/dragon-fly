package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.client.Glimpse;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Ride;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Палубу, на которой стоит игрок, ломают пополам. На какой бы половине он ни был, он едет с ней дальше без единого рывка. */
public class PartTest implements FabricClientGameTest {
	private static final float[] PARTS = {0, 0.25f, 0.5f, 0.75f};
	private static final Vec3 VELOCITY = new Vec3(4, 0, 2), SPIN = new Vec3(0, 0.8, 0);

	/** Один кадр: на какой конструкции игрок, где он на ней и где в мире. */
	private record Shot(long host, Vec3 place, Vec3 world) {
	}

	private ClientGameTestContext context;
	private TestServerContext server;

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("part")) {
			return;
		}
		this.context = context;
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			server = game.getServer();
			server.runCommand("gamerule minecraft:advance_time false");
			server.runCommand("time set 6000");
			server.runCommand("weather clear");
			server.runCommand("gamemode survival @a");
			// меньшая половина отваливается, большая остаётся прежней
			String piece = cut("отвалившаяся", 15.5, false), whole = cut("оставшаяся", 3.5, false);
			cut("part", 15.5, true);
			System.out.printf("РАСКОЛ: на отвалившейся половине %s; на оставшейся %s%n", piece, whole);
		}
	}

	/** @param photos снимать ли: снимок занимает лишний тик, и плавность тогда не измерить */
	private String cut(String name, double stand, boolean photos) {
		server.runCommand("tp @a 8 90 3");
		context.waitTicks(10);
		server.runCommand("fill 0 80 0 16 80 6 oak_planks");
		server.runCommand("fill 0 81 0 0 83 6 spruce_planks");
		server.runCommand("fill 16 81 0 16 83 6 glass");
		server.runCommand("setblock 13 81 1 lantern");
		server.runCommand("tp @a %s 81 3.5 %d 25".formatted(stand, stand > 9 ? 90 : -90));
		context.waitTicks(30);
		server.runCommand("construct assemble 0 80 0 16 83 6");
		context.waitFor(client -> !ClientConstructs.of(client.level).isEmpty());
		Deck deck = new Deck(context, server);
		for (int t = 0; t < 20; t++) {
			deck.sail(VELOCITY, SPIN);
		}
		long before = shot(0).host;
		if (photos) {
			context.takeScreenshot(name + "-0");
		}

		List<Shot> shots = new ArrayList<>();
		for (int t = 0; t < 30; t++) {
			if (t == 6) {
				server.runOnServer(minecraft -> {
					ServerConstruct construct = Deck.of(minecraft.overworld());
					BlockPos zero = construct.zero;
					// средний ряд: от нуля это x = 1 (нуль — в середине)
					for (int z = -3; z <= 3; z++) {
						minecraft.overworld().destroyBlock(zero.offset(1, -2, z), false);
					}
				});
			}
			if (t < 6) {
				deck.sail(VELOCITY, SPIN);
			} else {
				context.waitTick();
			}
			for (float part : PARTS) {
				shots.add(shot(part));
			}
			if (photos && t >= 6 && t <= 9) {
				context.takeScreenshot(name + "-" + (t - 5));
			}
		}
		int there = server.computeOnServer(minecraft -> ServerConstructs.of(minecraft.overworld()).all().size());
		int here = context.computeOnClient(client -> ClientConstructs.of(client.level).all().size());
		check(there == 2 && here == 2, "%s: конструкций на сервере %d, у игрока %d", name, there, here);
		Shot first = shots.getFirst(), last = shots.getLast();
		check(first.host == before && before != 0, "%s: игрок не на палубе", name);
		check(stand > 9 == (last.host != before), "%s: игрок едет не с той половиной", name);
		long server = this.server.computeOnServer(minecraft -> Ride.of(minecraft.getPlayerList().getPlayers().getFirst()).host());
		check(server == last.host, "%s: на сервере игрок едет с %d, а у себя — с %d", name, server, last.host);

		double drift = 0, jerk = 0;
		for (int i = 0; i < shots.size(); i++) {
			Shot now = shots.get(i);
			double slid = now.place.subtract(first.place).horizontalDistance();
			drift = Math.max(drift, slid);
			// кусок потом кренится, а игрок стоит прямо: подошва на склоне чуть сдвигается
			check(slid < (i < 40 ? 0.003 : 0.05), "%s: кадр %.2f — игрок сдвинулся по палубе на %.4f: %s", name, i / 4.0, slid, trace(shots, i));
			if (i >= 2 && !photos) {
				// за четверть тика скорость на такой палубе меняется не больше чем на сотую блока
				double change = now.world.subtract(shots.get(i - 1).world).subtract(shots.get(i - 1).world.subtract(shots.get(i - 2).world)).length();
				jerk = Math.max(jerk, change);
				check(change < 0.03, "%s: кадр %.2f — рывок на %.4f: %s", name, i / 4.0, change, trace(shots, i));
			}
		}
		this.server.runCommand("tp @a 0 100 200");
		this.server.runOnServer(minecraft -> List.copyOf(ServerConstructs.of(minecraft.overworld()).all()).forEach(construct -> {
			for (BlockPos pos : BlockPos.betweenClosed(construct.zero.offset(-10, -4, -5), construct.zero.offset(10, 4, 5))) {
				minecraft.overworld().removeBlock(pos, false);
			}
		}));
		context.waitFor(client -> ClientConstructs.of(client.level).isEmpty());
		return "сдвиг %.4f, рывок %.4f".formatted(drift, jerk);
	}

	private static String trace(List<Shot> shots, int at) {
		StringBuilder text = new StringBuilder();
		for (int i = Math.max(0, at - 6); i <= Math.min(shots.size() - 1, at + 2); i++) {
			text.append("\n").append(i / 4.0).append(": ").append(shots.get(i));
		}
		return text.toString();
	}

	private Shot shot(float part) {
		return context.computeOnClient(client -> {
			try (Glimpse ignored = new Glimpse(client.level, part)) {
				LocalPlayer player = client.player;
				Ride ride = Ride.of(player);
				Vec3 at = new Vec3(Mth.lerp(part, player.xo, player.getX()), Mth.lerp(part, player.yo, player.getY()), Mth.lerp(part, player.zo, player.getZ()));
				ClientConstruct construct = ride == null ? null : ClientConstructs.of(client.level).get(ride.host());
				return new Shot(construct == null ? 0 : construct.id, construct == null ? at : construct.frame().in(at.x, at.y, at.z), at);
			}
		});
	}
}
