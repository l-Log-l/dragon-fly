package dev.dragonfly.create.gametest;

import com.zurrtum.create.content.contraptions.actors.seat.SeatBlock;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.Construct;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.opengl.GL11;

/** Сиденья не должны стоить кадров: ни пустые, ни занятые, ни на корабле, ни в мире. Log, 29.12.2026: «сидушки фпс убивают». */
public class SeatsTest implements FabricClientGameTest {
	private static final int FRAMES = 240, WIDE = 7;

	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext game = context.worldBuilder().create()) {
			TestServerContext server = game.getServer();
			for (String command : List.of("gamerule minecraft:advance_time false", "gamerule minecraft:spawn_mobs false", "time set 3000", "weather clear", "gamemode creative @a",
					"fill 0 -54 0 8 -54 8 oak_planks", "tp @a 4.5 -53 7.5 180 25")) {
				server.runCommand(command);
			}
			game.getClientWorld().waitForChunksRender();
			double bare = frame(context, "пустая палуба в мире");
			server.runCommand("fill 1 -53 1 7 -53 5 create:red_seat");
			context.waitTicks(20);
			frame(context, "35 сидений в мире");
			sit(server, false);
			context.waitTicks(20);
			frame(context, "в мире сидят свиньи и игрок");
			server.runCommand("ride @a dismount");
			server.runCommand("kill @e[type=pig]");
			server.runCommand("tp @a 4.5 -53 7.5 180 25");
			context.waitTicks(10);
			server.runOnServer(minecraft -> {
				try {
					Construct ship = Construct.launch(minecraft.overworld(), new BlockPos(0, -54, 0));
					ship.body().setGravity(0);
				} catch (AssemblyException refused) {
					throw new AssertionError(refused.reason().getString());
				}
			});
			context.waitFor(client -> !Construct.all(client.level).isEmpty());
			context.waitTicks(30);
			frame(context, "35 сидений на корабле");
			double calm = tick(context, "на корабле, никто не сидит");
			sit(server, true);
			context.waitTicks(20);
			frame(context, "на корабле сидят свиньи и игрок, он стоит");
			double seated = tick(context, "на корабле сидят");
			server.runOnServer(minecraft -> {
				Construct.all(minecraft.overworld()).getFirst().body().setVelocity(new Vec3(2, 0.2, 0));
				Construct.all(minecraft.overworld()).getFirst().body().setSpin(new Vec3(0, 10, 0));
			});
			context.waitTicks(20);
			double worst = frame(context, "и он летит");
			seated = Math.max(seated, tick(context, "и он летит"));
			server.runOnServer(minecraft -> Construct.all(minecraft.overworld()).getFirst().body().setVelocity(new Vec3(0, 700, 0)));
			context.waitTicks(100);
			seated = Math.max(seated, tick(context, "высоко в небе"));
			if (seated > calm * 3 + 10) {
				throw new AssertionError(String.format(Locale.ROOT, "тик с сидящими %.2f мс, а без них %.2f", seated, calm));
			}
			if (worst > bare * 2.5) {
				throw new AssertionError(String.format(Locale.ROOT, "кадр с сиденьями %.2f мс, а без них %.2f", worst, bare));
			}
		}
	}

	private static void sit(TestServerContext server, boolean aboard) {
		server.runOnServer(minecraft -> {
			ServerLevel level = minecraft.overworld();
			for (int x = 1; x <= WIDE; x++) {
				for (int z = 1; z <= 2; z++) {
					BlockPos seat = new BlockPos(x, -53, z);
					Pig pig = EntityType.PIG.create(level, EntitySpawnReason.COMMAND);
					pig.setNoAi(true);
					pig.setPos(x + 0.5, -52, z + 0.5);
					level.addFreshEntity(pig);
					SeatBlock.sitDown(level, aboard ? Construct.all(level).getFirst().toYard(seat) : seat, pig);
				}
			}
			BlockPos own = new BlockPos(4, -53, 5);
			SeatBlock.sitDown(level, aboard ? Construct.all(level).getFirst().toYard(own) : own, minecraft.getPlayerList().getPlayers().getFirst());
		});
	}

	/** Сколько миллисекунд стоит тик со всеми кадрами и чем заняты игрок и сервер. */
	private static double tick(ClientGameTestContext context, String what) {
		Thread[] all = Thread.getAllStackTraces().keySet().stream().filter(one -> one.getName().equals("Render thread") || one.getName().equals("Server thread")).toArray(Thread[]::new);
		Map<String, Integer> busy = new HashMap<>();
		boolean[] stop = {false};
		Thread watch = new Thread(() -> {
			while (!stop[0]) {
				for (Thread one : all) {
					StackTraceElement[] stack = one.getStackTrace();
					if (one.getState() != Thread.State.RUNNABLE || stack.length == 0) {
						continue;
					}
					StringBuilder path = new StringBuilder(one.getName().substring(0, 6));
					int said = 0;
					for (StackTraceElement at : stack) {
						if (said < 5 && (at.getClassName().contains("minecraft") || at.getClassName().contains("dragonfly") || at.getClassName().contains("zurrtum"))) {
							path.append(" < ").append(at.getClassName().replaceAll(".*\\.", "")).append('.').append(at.getMethodName().replaceAll("[$][a-z]{3}000", "")).append(':').append(at.getLineNumber());
							said++;
						}
					}
					busy.merge(path.toString(), 1, Integer::sum);
				}
				try {
					Thread.sleep(1);
				} catch (InterruptedException done) {
					return;
				}
			}
		});
		watch.start();
		long from = System.nanoTime();
		context.waitTicks(40);
		double each = (System.nanoTime() - from) / 1e6 / 40;
		stop[0] = true;
		System.out.printf(Locale.ROOT, "СИДЕНЬЯ: ТИК %s — %.2f мс%n", what, each);
		busy.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(5).forEach(one -> System.out.println("СИДЕНЬЯ:    " + one.getValue() + " " + one.getKey()));
		return each;
	}

	/** Сколько миллисекунд стоит кадр и на что они уходят. */
	private static double frame(ClientGameTestContext context, String what) {
		return context.computeOnClient(client -> {
			Thread render = Thread.currentThread();
			Map<String, Integer> busy = new HashMap<>();
			boolean[] stop = {false};
			Thread watch = new Thread(() -> {
				while (!stop[0]) {
					String last = null;
					for (StackTraceElement at : render.getStackTrace()) {
						if (at.getClassName().contains("dragonfly") && !at.getClassName().contains("gametest") || at.getMethodName().contains("dragonfly$")) {
							last = at.getClassName().replaceAll(".*\\.", "") + "." + at.getMethodName() + ":" + at.getLineNumber();
							break;
						}
					}
					busy.merge(last == null ? "сама игра" : last, 1, Integer::sum);
					try {
						Thread.sleep(1);
					} catch (InterruptedException done) {
						return;
					}
				}
			});
			for (int i = 0; i < 40; i++) {
				client.gameRenderer.render(client.getDeltaTracker(), true);
			}
			GL11.glFinish();
			watch.start();
			long from = System.nanoTime();
			for (int i = 0; i < FRAMES; i++) {
				client.gameRenderer.render(client.getDeltaTracker(), true);
			}
			GL11.glFinish();
			double each = (System.nanoTime() - from) / 1e6 / FRAMES;
			stop[0] = true;
			StringBuilder top = new StringBuilder();
			busy.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(6).forEach(one -> top.append(one.getKey()).append(' ').append(one.getValue()).append(", "));
			System.out.printf(Locale.ROOT, "СИДЕНЬЯ: %s — %.2f мс на кадр; %s%n", what, each, top);
			return each;
		});
	}
}
