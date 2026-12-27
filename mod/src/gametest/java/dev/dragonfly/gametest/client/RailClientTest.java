package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.client.Glimpse;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Rails;
import dev.dragonfly.entity.Ride;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import net.minecraft.world.entity.vehicle.minecart.OldMinecartBehavior;
import net.minecraft.world.phys.Vec3;

/** Железнодорожный паром: вагонетки видно на рельсах корабля так же, как в мире, и на стыке с причалом они не прыгают. */
public class RailClientTest implements FabricClientGameTest {
	private static final int QUARTERS = 4;
	/** Столько тяготение отнимает у скорости за тик. */
	private static final double LIFT = 9.81 * 0.05 * 0.5;
	private static final Vec3 X = new Vec3(1, 0, 0), Y = new Vec3(0, 1, 0);
	private ClientGameTestContext context;
	private TestServerContext server;
	/** Где паром родился. */
	private Vec3 home;

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("rails")) {
			return;
		}
		this.context = context;
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			server = game.getServer();
			run("gamerule minecraft:advance_time false", "gamerule minecraft:random_tick_speed 0", "time set 12200", "weather clear", "gamemode spectator @a");
			context.runOnClient(client -> client.options.hideGui = true);
			build();
			run("tp @a 9.5 -54.5 11.5 145 28");
			context.waitTicks(30);
			// дальние чанки приходят позже и сдвигают горизонт
			game.getClientWorld().waitForChunksRender();
			Drawn.await(context);

			Path world = shot("0-world");
			run("construct launch 0 -61 0");
			context.waitFor(client -> !ClientConstructs.of(client.level).isEmpty());
			// за эти тики вода его уже приподняла, а родился он ровно по клеткам мира
			Vec3 now = server.computeOnServer(minecraft -> place(Deck.of(minecraft.overworld())));
			// середина коробки стоит на целом или на половине блока
			home = new Vec3(Math.rint(now.x * 2) / 2, Math.rint(now.y * 2) / 2, Math.rint(now.z * 2) / 2);
			sail(Vec3.ZERO, 0, 25);
			Path ship = shot("1-ship");
			double changed = Frames.changed(world, ship, 8, 20);
			System.out.printf("РЕЛЬСЫ: после спуска сменилось %.2f%% картинки%n", changed * 100);
			Chosen.looks(changed < 0.02, "на корабле вагонетки выглядят не так, как в мире: сменилось %.1f%% картинки", changed * 100);

			// крен: вагонетки стоят на своих рельсах, а не висят над ними отвесно
			sail(new Vec3(0.4, 1.5, 0), 0.3, 40);
			shot("2-tilt");
			sail(new Vec3(0.4, 0.2, 0), 0, 40);
			pier();
			run("tp @a -9.5 -56.5 8.5 -150 22");
			sail(new Vec3(0.4, 0.2, 0), 0, 20);
			cross();
		}
	}

	private static Vec3 place(ServerConstruct ship) {
		return ship.toWorld(ship.box().getCenter().add(Vec3.atLowerCornerOf(ship.zero)));
	}

	/** Плавно ведёт паром туда, где он родился, но со сдвигом {@code off} и креном {@code roll}, радиан. */
	private void sail(Vec3 off, double roll) {
		server.runOnServer(minecraft -> {
			ServerConstruct ship = Deck.of(minecraft.overworld());
			Vec3 x = ship.frame().turnOut(X), y = ship.frame().turnOut(Y);
			Vec3 spin = y.cross(new Vec3(0, Math.cos(roll), Math.sin(roll))).add(0, x.cross(X).y, 0);
			ServerConstructs.of(minecraft.overworld()).launch(ship, home.add(off).subtract(place(ship)).scale(4).add(0, LIFT, 0), spin.scale(4));
		});
		context.waitTick();
	}

	private void sail(Vec3 off, double roll, int ticks) {
		for (int i = 0; i < ticks; i++) {
			sail(off, roll);
		}
	}

	/** С причала на палубу едет ещё одна, а паром качается. Кадры — посреди тиков, как их видит игрок. */
	private void cross() {
		run("summon tnt_minecart -13.5 -60 0.5 {Motion:[0.3d,0d,0d],Tags:[\"last\"]}");
		context.waitFor(client -> last(client) != null);
		List<Double> path = new ArrayList<>();
		double[] most = {0, 0};
		int aboard = 0;
		for (int t = 0; aboard < 25; t++) {
			check(t < 90, "до палубы не доехала");
			sail(new Vec3(0.4, 0.15 + 0.1 * Math.sin(t * 0.3), 0), 0.03 * Math.sin(t * 0.2));
			boolean on = context.computeOnClient(client -> {
				AbstractMinecart cart = last(client);
				for (int i = 0; i < QUARTERS; i++) {
					float part = i / (float) QUARTERS;
					try (Glimpse ignored = new Glimpse(client.level, part)) {
						path.add(seen(Deck.of(client), cart, Deck.feet(cart, part)));
					}
				}
				return Ride.host(cart) != null;
			});
			aboard += on ? 1 : 0;
			if (aboard == 0 ? t % 8 == 4 : aboard % 5 == 1) {
				shot("3-cross-%02d".formatted(t));
				// снимок съедает лишний тик, и шаг через него не в счёт
				path.add(Double.NaN);
			}
		}
		for (int i = 8; i < path.size(); i++) {
			double step = path.get(i) - path.get(i - 1);
			if (!Double.isNaN(step)) {
				most[0] = Math.max(most[0], step);
				most[1] = Math.max(most[1], -step);
			}
		}
		System.out.printf("РЕЛЬСЫ: за четверть тика вагонетка сдвигается не больше чем на %.3f вперёд и %.3f назад%n", most[0], most[1]);
		check(most[0] < 0.3 && most[1] < 0.02, "вагонетка дёргается: %.3f вперёд, %.3f назад", most[0], most[1]);
		shot("4-aboard");
	}

	private static AbstractMinecart last(Minecraft client) {
		for (Entity entity : client.level.entitiesForRendering()) {
			if (entity instanceof MinecartTNT cart) {
				return cart;
			}
		}
		return null;
	}

	/** Насколько далеко вдоль палубы вагонетка нарисована, стоит ли она на причале или на корабле. */
	private static double seen(ClientConstruct ship, AbstractMinecart cart, Vec3 at) {
		OldMinecartBehavior rails = (OldMinecartBehavior) cart.getBehavior();
		Vec3 aboard = Rails.shown(cart, at), from = aboard == null ? at : aboard, on = rails.getPos(from.x, from.y, from.z);
		Vec3 drawn = on == null ? from : on;
		Vec3 world = aboard == null ? drawn : ship.toWorld(drawn);
		return ship.frame().in(world.x, world.y, world.z).x;
	}

	/** Причал с путями. Вплотную к парому его строить рано: он ушёл бы вместе с ним. */
	private void pier() {
		run("fill -26 -63 -4 -7 -61 4 stone_bricks", "fill -26 -61 0 -7 -61 0 redstone_block", "fill -26 -60 0 -7 -60 0 powered_rail",
				"fill -26 -60 -4 -7 -60 -4 stone_brick_wall", "fill -26 -60 4 -7 -60 4 stone_brick_wall", "setblock -7 -59 -4 lantern", "setblock -7 -59 4 lantern", "setblock -15 -59 4 lantern",
				"setblock -13 -60 2 barrel", "setblock -14 -60 2 barrel", "setblock -14 -59 2 barrel", "setblock -10 -60 -2 chest[facing=south]");
	}

	/** Море и паром: палуба, борта, сквозной путь и круг с горкой. */
	private void build() {
		run("fill -26 -63 -12 16 -61 12 water", "fill -6 -61 -5 7 -61 5 spruce_planks", "fill -6 -60 -5 7 -60 -5 spruce_fence", "fill -6 -60 5 7 -60 5 spruce_fence", "fill 7 -60 -5 7 -60 5 spruce_fence", "fill 7 -60 0 7 -60 0 spruce_planks",
				"fill -6 -61 0 -2 -61 0 redstone_block", "fill -6 -60 0 -2 -60 0 powered_rail", "setblock -1 -60 0 rail", "fill 0 -60 0 6 -60 0 powered_rail",
				"setblock -6 -59 -5 lantern", "setblock -6 -59 5 lantern", "setblock 7 -59 -5 lantern", "setblock 7 -59 5 lantern");
		run("setblock 0 -60 4 spruce_planks");
		for (int x = -4; x <= 4; x++) {
			run("setblock " + x + " -60 2 rail");
		}
		run("setblock 4 -60 3 rail");
		for (int x = 4; x >= -4; x--) {
			run("setblock " + x + (x == 0 ? " -59" : " -60") + " 4 rail");
		}
		run("setblock -4 -60 3 rail");
		// мачта и груз
		run("fill 3 -60 -3 3 -53 -3 stripped_spruce_log", "fill 0 -58 -3 2 -54 -3 white_wool", "fill 4 -58 -3 6 -54 -3 white_wool", "setblock -4 -60 -3 barrel", "setblock -3 -60 -3 barrel",
				"setblock -4 -59 -3 barrel", "setblock -2 -60 -3 composter");
		run("summon chest_minecart 5.5 -60 0.5", "summon hopper_minecart 3.5 -60 0.5", "summon minecart -1.5 -60 2.5", "summon furnace_minecart 2.2 -60 4.5");
	}

	private void run(String... commands) {
		for (String command : commands) {
			server.runCommand(command);
		}
	}

	private Path shot(String name) {
		return context.takeScreenshot("rails-" + name);
	}
}
