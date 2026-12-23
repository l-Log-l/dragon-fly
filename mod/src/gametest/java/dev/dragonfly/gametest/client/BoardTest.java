package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.client.Glimpse;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.entity.Walking;
import dev.dragonfly.gametest.mixin.ServerGamePacketListenerImplAccessor;
import java.util.function.IntFunction;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.vehicle.boat.Boat;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** Игрок на летящей палубе: стоит, идёт, прыгает, крадётся к краю — так же, как на земле. */
public class BoardTest implements FabricClientGameTest {
	private static final float[] PARTS = {0, 0.25f, 0.5f, 0.75f, 0.999f};

	private ClientGameTestContext context;
	private TestServerContext server;
	private Deck deck;

	/** Где игрок на палубе: место подошвы от её нуля и взгляд относительно неё. */
	private record Place(Vec3 feet, float yaw) {
		double far(Place other) {
			return Math.hypot(feet.x - other.feet.x, feet.z - other.feet.z);
		}
	}

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("board")) {
			return;
		}
		this.context = context;
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			server = game.getServer();
			deck = new Deck(context, server);
			server.runCommand("gamerule minecraft:advance_time false");
			server.runCommand("time set 6000");
			server.runCommand("weather clear");
			server.runCommand("gamemode survival @a");
			server.runCommand("fill 0 -40 0 14 -40 14 oak_planks");
			server.runCommand("fill 14 -39 0 14 -37 14 spruce_planks");
			server.runCommand("fill 2 -39 12 2 -37 12 oak_log");
			server.runCommand("tp @a 3.5 -39 3.5 -45 10");
			context.waitTicks(20);
			game.getClientWorld().waitForChunksRender();

			// как игрок идёт по неподвижным блокам мира
			Vec3 from = feet();
			context.getInput().holdKeyFor(options -> options.keyUp, 20);
			context.waitTicks(10);
			double ground = feet().subtract(from).horizontalDistance();
			server.runCommand("tp @a 3.5 -39 3.5 -45 10");
			context.waitTicks(10);

			int teleports = teleports();
			server.runCommand("construct assemble 0 -40 0 14 -37 14");
			context.waitFor(client -> !ClientConstructs.of(client.level).isEmpty());
			Place place = null;
			double sunk = 0;
			for (int i = 0; i < 20; i++) {
				steer(Vec3.ZERO, Vec3.ZERO);
				sunk = Math.max(sunk, -39 - context.computeOnClient(client -> client.player.getY()));
			}
			place = place(1);
			check(sunk < 0.3, "палуба собралась под ногами, игрок провалился на %.3f", sunk);
			check(Math.abs(place.feet.y - 2) < 0.01 || Math.abs(place.feet.y - Math.rint(place.feet.y)) < 0.01, "игрок не на палубе: %s", place);

			// стоит: летит по прямой и кружится
			context.takeScreenshot("board-0");
			double[] still = stand("стоит, палуба кружится", place, 40, t -> new Vec3(4, 0.5, 2), t -> new Vec3(0, 1, 0), 0.004);
			context.takeScreenshot("board-1");
			// палуба качается: коробка игрока прямая, поэтому подошва на склоне чуть сдвигается
			double[] sway = stand("стоит, палуба качается", place(1), 60, t -> new Vec3(-2, 0.5, 3 * Math.cos(t * 0.1)), t -> new Vec3(0.25 * Math.cos(t * 0.1), 0.7, 0.2 * Math.sin(t * 0.1)), 0.05);
			context.takeScreenshot("board-2");
			check(teleports() == teleports, "сервер переставлял игрока: %d раз", teleports() - teleports);

			// идёт
			level();
			Place start = place(1);
			context.getInput().holdKey(options -> options.keyUp);
			Place middle = null;
			for (int t = 0; t < 30; t++) {
				if (t == 20) {
					context.getInput().releaseKey(options -> options.keyUp);
				}
				if (t == 10) {
					middle = place(1);
				}
				steer(new Vec3(3, 0, -2), new Vec3(0, 1, 0));
			}
			Place end = place(1);
			double walked = end.far(start);
			check(Math.abs(walked - ground) < 0.03 * ground, "по палубе прошёл %.3f, по земле %.3f", walked, ground);
			Vec3 whole = end.feet.subtract(start.feet), half = middle.feet.subtract(start.feet);
			double bend = Math.abs(whole.x * half.z - whole.z * half.x) / whole.horizontalDistance();
			check(bend < 0.02, "идёт не прямо: %.3f", bend);

			// прыгает: палуба летит ровно — приземлится туда же, кружится — его чуть отнесёт наружу, как и в жизни
			Place low = place(1);
			double[] ahead = jump(new Vec3(5, 0, 5), Vec3.ZERO);
			double[] around = jump(new Vec3(5, 0, 5), new Vec3(0, 1, 0));
			check(ahead[0] > 1.2 && ahead[0] < 1.3, "прыгнул на %.3f", ahead[0]);
			check(ahead[1] < 0.05, "приземлился в стороне: %.3f", ahead[1]);
			check(around[1] < 0.8, "на кружащейся палубе приземлился в стороне: %.3f", around[1]);

			// свинья, предмет и лодка на палубе: у игрока они там же, где на сервере
			double[] others = others();

			// садится в лодку и встаёт из неё
			int moved = teleports();
			server.runOnServer(minecraft -> {
				ServerPlayer player = minecraft.getPlayerList().getPlayers().getFirst();
				player.startRiding(minecraft.overworld().getEntitiesOfClass(Boat.class, player.getBoundingBox().inflate(20)).getFirst());
			});
			for (int t = 0; t < 10; t++) {
				steer(new Vec3(5, 0, 5), new Vec3(0, 0.5, 0));
			}
			Place sits = place(1);
			double[] seat = stand("сидит в лодке", sits, 20, t -> new Vec3(5, 0, 5), t -> new Vec3(0, 0.5, 0), 0.02);
			server.runOnServer(minecraft -> minecraft.getPlayerList().getPlayers().getFirst().stopRiding());
			for (int t = 0; t < 30; t++) {
				steer(new Vec3(5, 0, 5), new Vec3(0, 0.5, 0));
			}
			Place stood = place(1);
			check(stood.far(sits) < 2 && Math.abs(stood.feet.y - low.feet.y) < 0.6, "встал из лодки в стороне: %s, сидел %s", stood, sits);
			stand("встал из лодки", stood, 20, t -> new Vec3(5, 0, 5), t -> new Vec3(0, 0.5, 0), 0.004);
			int trips = teleports() - moved;
			check(trips <= 2, "сервер переставлял игрока: %d раз", trips);
			teleports += trips;
			server.runOnServer(minecraft -> minecraft.overworld().getEntitiesOfClass(Boat.class, minecraft.getPlayerList().getPlayers().getFirst().getBoundingBox().inflate(20)).forEach(Entity::discard));

			// крадётся к краю и не падает
			context.runOnClient(client -> client.player.setYRot(client.player.getYRot() + 180));
			context.getInput().holdKey(options -> options.keyShift);
			context.getInput().holdKey(options -> options.keyUp);
			for (int t = 0; t < 120; t++) {
				steer(new Vec3(2, 0, 0), new Vec3(0, -0.5, 0));
			}
			context.getInput().releaseKey(options -> options.keyUp);
			Place edge = place(1);
			context.getInput().releaseKey(options -> options.keyShift);
			check(Math.abs(edge.feet.y - low.feet.y) < 0.01, "упал с края: %s", edge);
			check(edge.far(start) > 1, "к краю не дошёл: %s", edge);
			check(teleports() == teleports, "сервер переставлял игрока: %d раз", teleports() - teleports);
			context.takeScreenshot("board-3");
			System.out.printf("НА ПАЛУБЕ: провалился при сборке %.4f; сдвиг в кадрах: кружится %.5f (взгляд %.4f°), качается %.4f (взгляд %.4f°); прошёл %.3f против %.3f; "
					+ "прыжок %.3f, приземлился в %.4f, на кружащейся — в %.4f; у других: свинья %.4f, предмет %.4f, лодка %.4f; в лодке %.5f, встал в %.2f%n",
					sunk, still[0], still[1], sway[0], sway[1], walked, ground, ahead[0], ahead[1], around[1], others[0], others[1], others[2], seat[0], stood.far(sits));
		}
	}

	/** Игрок стоит, палуба движется: в каждом кадре он на своём месте, и на сервере тоже. */
	private double[] stand(String what, Place place, int ticks, IntFunction<Vec3> velocity, IntFunction<Vec3> spin, double error) {
		double[] worst = {0, 0};
		StringBuilder trace = new StringBuilder();
		for (int t = 0; t < ticks; t++) {
			steer(velocity.apply(t), spin.apply(t));
			trace.append("\n").append(t).append(": ").append(trace());
			for (float part : PARTS) {
				Place now = place(part);
				worst[0] = Math.max(worst[0], now.far(place));
				worst[1] = Math.max(worst[1], Math.abs(Mth.wrapDegrees(now.yaw - place.yaw)));
				check(now.far(place) < error, "%s: тик %d, кадр %.2f — сдвинулся на %.4f%s", what, t, part, now.far(place), trace);
			}
			Vec3 there = server.computeOnServer(minecraft -> {
				ServerPlayer player = minecraft.getPlayerList().getPlayers().getFirst();
				return Deck.of(minecraft.overworld()).frame().in(player.getX(), player.getY(), player.getZ());
			});
			double apart = Math.hypot(there.x - place.feet.x, there.z - place.feet.z);
			check(apart < 2 * error + 0.01, "%s: тик %d — на сервере в стороне на %.4f", what, t, apart);
		}
		check(worst[1] < 1, "%s: взгляд ушёл на %.3f°", what, worst[1]);
		return worst;
	}

	/** Ставит на палубу существ и смотрит на них глазами игрока: насколько они гуляют по палубе от кадра к кадру. */
	private double[] others() {
		for (int t = 0; t < 10; t++) {
			steer(new Vec3(5, 0, 5), new Vec3(0, 0.5, 0));
		}
		int[] ids = server.computeOnServer(minecraft -> {
			ServerLevel level = minecraft.overworld();
			ServerConstruct construct = Deck.of(level);
			ServerPlayer player = minecraft.getPlayerList().getPlayers().getFirst();
			Pig pig = new Pig(EntityType.PIG, level);
			pig.setNoAi(true); // такая не падает и ни на чём не стоит: её держит сама палуба
			ItemEntity item = new ItemEntity(level, 0, 0, 0, new ItemStack(Items.DIAMOND), 0, 0, 0);
			Boat boat = new Boat(EntityType.OAK_BOAT, level, () -> Items.OAK_BOAT);
			Entity[] all = {pig, item, boat};
			int[] numbers = new int[3];
			for (int i = 0; i < 3; i++) {
				Vec3 at = construct.frame().in(player.getX(), player.getY(), player.getZ()).add(i == 0 ? 2.5 : 0, 0.05, i == 0 ? 0 : i == 1 ? 3 : -2.5);
				Vec3 there = construct.frame().out(at.x, at.y, at.z);
				all[i].setPos(there.x, there.y, there.z);
				level.addFreshEntity(all[i]);
				numbers[i] = all[i].getId();
			}
			return numbers;
		});
		for (int t = 0; t < 20; t++) {
			steer(new Vec3(5, 0, 5), new Vec3(0, 0.5, 0));
		}
		Vec3[] places = new Vec3[3];
		double[] worst = new double[3];
		for (int t = 0; t < 40; t++) {
			steer(new Vec3(5, 0, 5 * Math.cos(t * 0.1)), new Vec3(0, 0.5, 0));
			int tick = t;
			Vec3[] there = server.computeOnServer(minecraft -> {
				Vec3[] at = new Vec3[3];
				for (int i = 0; i < 3; i++) {
					Entity entity = minecraft.overworld().getEntity(ids[i]);
					at[i] = Deck.of(minecraft.overworld()).frame().in(entity.getX(), entity.getY(), entity.getZ());
				}
				return at;
			});
			context.runOnClient(client -> {
				ClientConstruct construct = Deck.of(client);
				for (float part : PARTS) {
					try (Glimpse ignored = new Glimpse(client.level, part)) {
						for (int i = 0; i < 3; i++) {
							Entity entity = client.level.getEntity(ids[i]);
							check(entity != null, "существа %d у игрока нет", i);
							Vec3 at = construct.frame().in(Mth.lerp(part, entity.xOld, entity.getX()), Mth.lerp(part, entity.yOld, entity.getY()), Mth.lerp(part, entity.zOld, entity.getZ()));
							if (places[i] == null) {
								places[i] = at;
							}
							worst[i] = Math.max(worst[i], at.distanceTo(places[i]));
							check(at.distanceTo(places[i]) < 0.03, "%s: тик %d, кадр %.2f — сдвинулось на %.4f", entity.getName().getString(), tick, part, at.distanceTo(places[i]));
							check(at.distanceTo(there[i]) < 0.03, "%s: тик %d — на сервере в стороне на %.4f", entity.getName().getString(), tick, at.distanceTo(there[i]));
						}
					}
				}
			});
		}
		server.runOnServer(minecraft -> {
			minecraft.overworld().getEntity(ids[0]).discard();
			minecraft.overworld().getEntity(ids[1]).discard();
		});
		context.takeScreenshot("board-others");
		return worst;
	}

	/** Прыжок на палубе, которая уже летит с этой скоростью: высота и на сколько в стороне приземлился. */
	private double[] jump(Vec3 velocity, Vec3 spin) {
		for (int t = 0; t < 25; t++) {
			steer(velocity, spin);
		}
		Place from = place(1);
		context.getInput().holdKeyFor(options -> options.keyJump, 1);
		double height = 0;
		for (int t = 0; t < 20; t++) {
			steer(velocity, spin);
			height = Math.max(height, place(1).feet.y - from.feet.y);
		}
		Place to = place(1);
		check(Math.abs(to.feet.y - from.feet.y) < 0.01, "не на палубе: %s", to);
		return new double[]{height, to.far(from)};
	}

	/** Выравнивает палубу. */
	private void level() {
		server.runOnServer(minecraft -> {
			ServerConstruct construct = Deck.of(minecraft.overworld());
			ServerConstructs.of(minecraft.overworld()).launch(construct, Vec3.ZERO, Vec3.ZERO);
		});
		for (int i = 0; i < 40; i++) {
			Vec3 up = server.computeOnServer(minecraft -> Deck.of(minecraft.overworld()).frame().turnOut(new Vec3(0, 1, 0)));
			// ось от нынешнего «вверх» к настоящему
			steer(Vec3.ZERO, new Vec3(-up.z, 0, up.x).scale(4));
		}
	}

	private void steer(Vec3 velocity, Vec3 spin) {
		deck.sail(velocity, spin);
	}

	private Vec3 feet() {
		return context.computeOnClient(client -> client.player.position());
	}

	/** Место игрока на палубе в кадре {@code part}. */
	private Place place(float part) {
		return context.computeOnClient(client -> {
			ClientConstruct construct = Deck.of(client);
			try (Glimpse ignored = new Glimpse(client.level, part)) {
				LocalPlayer player = client.player;
				Frame frame = construct.frame();
				Vec3 at = frame.in(Mth.lerp(part, player.xo, player.getX()), Mth.lerp(part, player.yo, player.getY()), Mth.lerp(part, player.zo, player.getZ()));
				return new Place(at, player.getViewYRot(part) - Frame.ZERO.yawTo(frame));
			}
		});
	}

	private String trace() {
		return context.computeOnClient(client -> {
			ClientConstruct construct = Deck.of(client);
			LocalPlayer player = client.player;
			Ride ride = Ride.of(player);
			Vec3 at = construct.frame().in(player.getX(), player.getY(), player.getZ());
			return "место %s, палуба в %.3f %.3f %.3f, едет %s, с ней %s, опора %d, перенос %s, поправка %s".formatted(at, construct.frame().x, construct.frame().y,
					construct.frame().z, construct.moving(), ride.host() == construct.id, ride.footing().on, Walking.drift(player), ride.slip());
		});
	}

	private int teleports() {
		return server.computeOnServer(minecraft -> ((ServerGamePacketListenerImplAccessor) minecraft.getPlayerList().getPlayers().getFirst().connection).dragonfly$teleports());
	}
}
