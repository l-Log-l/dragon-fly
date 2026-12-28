package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.client.Glimpse;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.entity.Ride;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

/** Игрок стоит на летящей палубе, а вести о ней опаздывают. Видно должно быть, как она летит дальше, и сам он не должен шелохнуться. */
public class LateClientTest implements FabricClientGameTest {
	private static final float[] PARTS = {0, 0.25f, 0.5f, 0.75f};
	private static final Vec3 VELOCITY = new Vec3(8, 0, 6), SPIN = new Vec3(0, 0.5, 0);
	/** Как далеко палуба уходит за четверть тика. */
	private static final double STEP = VELOCITY.length() / 80;

	/** Один кадр: где видно палубу и где на ней игрок. */
	private record Shot(Frame deck, Vec3 place, float yaw) {
	}

	private ClientGameTestContext context;
	private Deck deck;
	private final List<Shot> shots = new ArrayList<>();
	/** Где палуба была на самом деле, тик за тиком. */
	private final List<Frame> truth = new ArrayList<>();
	/** Середина палубы от её нуля: по ней и судим, дальше от середины к ходу прибавился бы поворот. */
	private Vec3 middle;

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("late")) {
			return;
		}
		this.context = context;
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			TestServerContext server = game.getServer();
			deck = new Deck(context, server);
			server.runCommand("gamerule minecraft:advance_time false");
			server.runCommand("time set 6000");
			server.runCommand("weather clear");
			server.runCommand("gamemode survival @a");
			server.runCommand("tp @a 8 90 3");
			context.waitTicks(10);
			server.runCommand("fill 0 80 0 16 80 6 oak_planks");
			server.runCommand("fill 0 81 0 0 83 6 spruce_planks");
			server.runCommand("tp @a 3.5 81 3.5 -90 25");
			context.waitTicks(30);
			server.runCommand("construct assemble 0 80 0 16 83 6");
			context.waitFor(client -> !ClientConstructs.of(client.level).isEmpty());
			for (int t = 0; t < 20; t++) {
				deck.sail(VELOCITY, SPIN);
			}
			middle = context.computeOnClient(client -> Deck.of(client).box().getCenter());
			fly(130);

			String even = watch("ровно", 0.02, 0.01, () -> fly(20));
			String one = watch("весть опоздала", 0.2, 0.01, () -> stall(1));
			fly(150);
			String five = watch("пять тиков тишины", 0.45, 0.05, () -> stall(5));
			String again = watch("и снова пять", 0.05, 0.02, () -> stall(5));
			String slow = watch("сервер вчетверо медленнее", 0.45, 0.08, () -> slow(24, 4));
			System.out.println("ОПОЗДАНИЕ: " + String.join("; ", even, one, five, again, slow));
			Late.open();
			// сервер замер, а игрок об этом ещё не слышал и ведёт палубу наугад. Вернулась ли она, проверит Hush
			fly(150);
			Late.shut();
			server.runCommand("tick freeze");
			context.waitTicks(5);
			Late.open();
		} finally {
			Late.open();
		}
	}

	private void fly(int ticks) {
		for (int i = 0; i < ticks; i++) {
			tick();
		}
	}

	private void stall(int ticks) {
		Late.shut();
		fly(ticks);
		Late.open();
		fly(40);
	}

	/** Вести приходят по одной раз в столько тиков. */
	private void slow(int steps, int every) {
		Late.shut();
		for (int i = 0; i < steps; i++) {
			context.runOnClient(client -> Late.let(1));
			fly(every);
		}
	}

	private void tick() {
		deck.sail(VELOCITY, SPIN);
		truth.add(deck.server().computeOnServer(minecraft -> Deck.of(minecraft.overworld()).frame()));
		for (float part : PARTS) {
			shots.add(context.computeOnClient(client -> {
				try (Glimpse ignored = new Glimpse(client.level, part)) {
					LocalPlayer player = client.player;
					ClientConstruct construct = Deck.of(client);
					check(Ride.of(player) != null && Ride.of(player).host() == construct.id, "игрок уже не на палубе");
					return new Shot(construct.frame(), Deck.sole(construct, player, part), construct.frame().yawTo(Frame.ZERO));
				}
			}));
		}
	}

	/**
	 * @param rough на какую долю хода скорость показа может смениться за четверть тика
	 * @param slip на сколько блоков игрок может съехать
	 */
	private String watch(String name, double rough, double slip, Runnable flight) {
		shots.clear();
		truth.clear();
		flight.run();
		double jerk = 0, slid = 0, astray = 0;
		for (int i = 0; i < shots.size(); i++) {
			Vec3 now = middle(shots.get(i));
			slid = Math.max(slid, shots.get(i).place.distanceTo(shots.getFirst().place));
			astray = Math.max(astray, off(now));
			if (i >= 2) {
				Vec3 before = middle(shots.get(i - 1));
				jerk = Math.max(jerk, now.subtract(before).distanceTo(before.subtract(middle(shots.get(i - 2)))) / STEP);
			}
		}
		String what = String.format(Locale.ROOT, "%s — рывок %.2f хода, сдвиг %.4f, в стороне от пути %.3f", name, jerk, slid, astray);
		check(jerk < rough, "%s", what);
		check(slid < slip, "%s", what);
		check(astray < 0.1, "%s", what);
		return what;
	}

	private Vec3 middle(Shot shot) {
		return middle(shot.deck);
	}

	private Vec3 middle(Frame deck) {
		return deck.out(middle.x, middle.y, middle.z);
	}

	/** Далеко ли эта точка от пути, которым палуба прошла на самом деле. Начало и конец не в счёт: там путь ещё не записан. */
	private double off(Vec3 at) {
		double least = Double.POSITIVE_INFINITY;
		for (int i = 1; i < truth.size(); i++) {
			Vec3 from = middle(truth.get(i - 1)), way = middle(truth.get(i)).subtract(from);
			double part = at.subtract(from).dot(way) / way.lengthSqr();
			if (i == 1 && part < 0 || i == truth.size() - 1 && part > 1) {
				return 0;
			}
			least = Math.min(least, at.distanceTo(from.add(way.scale(Math.clamp(part, 0, 1)))));
		}
		return least;
	}
}
