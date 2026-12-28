package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.gametest.mixin.PlayerChunkSenderAccessor;
import dev.dragonfly.gametest.mixin.ServerGamePacketListenerImplAccessor;
import dev.dragonfly.yard.Yard;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.renderer.item.properties.numeric.CompassAngle;
import net.minecraft.client.renderer.item.properties.numeric.CompassAngleState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.Vec3;

/**
 * Дом игрока — на корабле. Игрок ушёл далеко, корабль лёг на диск, но компас ведёт к нему. Игрок погибает и возрождается у своей
 * кровати, а корабль в это время плывёт: стоять надо на палубе с первого же мига. И когда его просто переносят туда командой, а блоки корабля
 * по медленной связи идут следом, — тоже.
 */
public class HomeClientTest implements FabricClientGameTest {
	private static final Vec3 VELOCITY = new Vec3(4, 1, 2), SPIN = new Vec3(0.05, 0.4, 0);
	/** Столько тиков чанки корабля до игрока не доходят. */
	private static final int HELD = 15;

	private TestServerContext server;

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("home")) {
			return;
		}
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			server = game.getServer();
			for (String command : List.of("gamerule minecraft:advance_time false", "gamerule minecraft:immediate_respawn true", "gamerule minecraft:keep_inventory true", "time set 6000", "weather clear",
					"gamemode survival @a", "tp @a 4.5 121 2.5 0 15", "fill 0 118 0 8 118 8 oak_planks", "fill 0 119 0 8 119 8 oak_fence", "fill 1 119 1 7 119 7 air",
					"setblock 3 119 5 red_bed[facing=east,part=foot]", "setblock 4 119 5 red_bed[facing=east,part=head]", "setblock 6 119 6 lodestone",
					"give @a compass[lodestone_tracker={target:{dimension:\"minecraft:overworld\",pos:[I;6,119,6]},tracked:true}]")) {
				server.runCommand(command);
			}
			server.runOnServer(minecraft -> player(minecraft).setRespawnPosition(new ServerPlayer.RespawnConfig(LevelData.RespawnData.of(Level.OVERWORLD, new BlockPos(4, 119, 5), 0, 0), false), false));
			context.waitTicks(20);
			server.runCommand("construct assemble 0 118 0 8 119 8");
			context.waitFor(client -> !ClientConstructs.of(client.level).isEmpty());
			Deck deck = new Deck(context, server);
			for (int t = 0; t < 30; t++) {
				deck.sail(VELOCITY, SPIN);
			}
			BlockPos bed = server.computeOnServer(minecraft -> player(minecraft).getRespawnConfig().respawnData().pos());
			BlockPos stone = server.computeOnServer(minecraft -> player(minecraft).getInventory().getItem(0).get(DataComponents.LODESTONE_TRACKER).target().orElseThrow().pos());
			check(Yard.contains(bed) && Yard.contains(stone), "после сборки дом в %s, а компас ведёт в %s", bed, stone);

			// ушёл: корабля не видно и нигде нет, но компас знает, где он
			Vec3 last = server.computeOnServer(minecraft -> Deck.of(minecraft.overworld()).toWorld(Vec3.atCenterOf(stone)));
			server.runCommand("tp @a 1500 -60 900 0 15");
			context.waitFor(client -> client.level.hasChunk(1500 >> 4, 900 >> 4) && ClientConstructs.of(client.level).isEmpty(), 400);
			for (int t = 0; server.computeOnServer(minecraft -> !ServerConstructs.of(minecraft.overworld()).isEmpty()); t++) {
				check(t < 400, "корабль так и не лёг на диск");
				context.waitTick();
			}
			context.waitTicks(25);
			BlockPos told = context.computeOnClient(client -> ClientConstructs.of(client.level).where(stone));
			check(told != null && told.getCenter().distanceTo(last) < 60, "корабль был в %s, а компас ведёт в %s", last, told);
			float needle = context.computeOnClient(client -> {
				Vec3 way = told.getCenter().subtract(client.player.position());
				client.player.setYRot((float) (Mth.atan2(way.z, way.x) * Mth.RAD_TO_DEG) - 90);
				return new CompassAngle(false, CompassAngleState.CompassTarget.LODESTONE).get(client.player.getInventory().getItem(0), client.level, client.player, 0);
			});
			check(Math.min(needle, 1 - needle) < 0.01, "игрок смотрит на корабль, а стрелка — на %.0f° в сторону", needle * 360);
			context.waitTicks(10);
			context.takeScreenshot("home-0-compass");

			// погиб — и снова дома
			int teleports = teleports();
			server.runCommand("kill @a");
			int back = -1;
			Vec3 place = null;
			double worst = 0;
			for (int t = 0; back < 0 || t < back + 40; t++) {
				check(t < 200, "за %d тиков не возродился на корабле", t);
				if (server.computeOnServer(minecraft -> ServerConstructs.of(minecraft.overworld()).all().stream().anyMatch(ServerConstruct::embodied))) {
					deck.sail(VELOCITY, SPIN);
				} else {
					context.waitTick();
				}
				Vec3 now = context.computeOnClient(client -> {
					Construct ship = Ride.host(client.player);
					return ship == null || !client.player.isAlive() || !client.player.connection.hasClientLoaded() ? null : Deck.sole(ship, client.player);
				});
				check(back < 0 || now != null, "на тике %d уже не на корабле", t);
				if (now != null && back < 0) {
					back = t;
					context.takeScreenshot("home-1-woke");
					check(now.distanceTo(Vec3.atBottomCenterOf(bed.subtract(zero()))) < 3, "возродился в %s, а кровать в %s", now, bed.subtract(zero()));
				} else if (now != null && t == back + 5) {
					place = now;
				} else if (place != null) {
					worst = Math.max(worst, now.distanceTo(place));
				}
			}
			context.takeScreenshot("home-2-later");
			check(worst < 0.02, "стоит на палубе, а сдвинулся на %.3f", worst);
			check(teleports() - teleports == 1, "сервер переставлял игрока %d раз", teleports() - teleports);
			double[] feet = context.computeOnClient(client -> new double[] {client.player.getHealth(), client.player.onGround() ? 1 : 0});
			check(feet[0] == 20 && feet[1] == 1, "здоровья %.1f, стоит %s", feet[0], feet[1] == 1);
			double apart = server.computeOnServer(minecraft -> {
				ServerConstruct ship = Deck.of(minecraft.overworld());
				check(Ride.host(player(minecraft)) == ship, "для сервера игрок не на корабле");
				return Deck.sole(ship, player(minecraft)).y;
			});
			check(Math.abs(apart - Math.rint(apart)) < 0.01, "для сервера игрок стоит на высоте %.3f", apart);
			System.out.printf("ДОМ: возродился через %d тиков, потом сдвинулся на %.4f%n", back, worst);
			visit(deck, bed);
		}
	}

	/** Переносит игрока на корабль издалека, а блоки корабля придерживает: так бывает, когда корабль велик, а связь медленная. */
	private void visit(Deck deck, BlockPos bed) {
		ClientGameTestContext context = deck.context();
		server.runCommand("tp @a 1500 -60 900 0 15");
		context.waitFor(client -> client.level.hasChunk(1500 >> 4, 900 >> 4) && ClientConstructs.of(client.level).isEmpty(), 400);
		int teleports = teleports();
		Vec3 place = server.computeOnServer(minecraft -> {
			ServerPlayer player = player(minecraft);
			ServerConstruct ship = ServerConstructs.of(minecraft.overworld()).fetch(bed);
			Vec3 at = ship.toWorld(Vec3.atBottomCenterOf(bed.offset(-2, 0, -3)));
			hold(player, true);
			player.teleportTo(at.x, at.y, at.z);
			return Deck.sole(ship, player);
		});
		double worst = 0;
		int known = -1, whole = -1;
		for (int t = 0; t < 60; t++) {
			if (t == HELD) {
				server.runOnServer(minecraft -> hold(player(minecraft), false));
			}
			deck.sail(VELOCITY, SPIN);
			Vec3 now = context.computeOnClient(client -> ClientConstructs.of(client.level).isEmpty() ? null : Deck.sole(Deck.of(client), client.player));
			if (now != null) {
				known = known < 0 ? t : known;
				worst = Math.max(worst, now.distanceTo(place));
				whole = whole < 0 && context.computeOnClient(client -> Deck.of(client).whole()) ? t : whole;
			}
		}
		context.takeScreenshot("home-3-visit");
		System.out.printf("ДОМ: перенесли, корабль известен с тика %d, а блоки его пришли на %d; за это время и после игрок сдвинулся на %.3f, сервер переставил его %d раз%n",
				known, whole, worst, teleports() - teleports);
		check(known >= 0 && known < 5 && whole >= HELD, "корабль известен с тика %d, а блоки его пришли на %d", known, whole);
		check(worst < 0.02, "перенесли на палубу, а он сдвинулся на %.3f", worst);
		check(teleports() - teleports == 1, "сервер переставлял игрока %d раз", teleports() - teleports);
	}

	/** Не даёт серверу слать игроку чанки: он будто бы ещё не разобрал прежние. */
	private static void hold(ServerPlayer player, boolean on) {
		((PlayerChunkSenderAccessor) player.connection.chunkSender).dragonfly$unread(on ? 100 : 0);
	}

	private static ServerPlayer player(MinecraftServer minecraft) {
		return minecraft.getPlayerList().getPlayers().getFirst();
	}

	private BlockPos zero() {
		return server.computeOnServer(minecraft -> {
			ServerLevel level = minecraft.overworld();
			return new BlockPos(Deck.of(level).zero);
		});
	}

	private int teleports() {
		return server.computeOnServer(minecraft -> ((ServerGamePacketListenerImplAccessor) player(minecraft).connection).dragonfly$teleports());
	}
}
