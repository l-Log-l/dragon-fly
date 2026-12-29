package dev.dragonfly.create.gametest;

import com.zurrtum.create.client.flywheel.impl.FabricFlwConfig;
import com.zurrtum.create.client.flywheel.impl.config.CClient;
import com.zurrtum.create.client.flywheel.impl.visual.DynamicVisualContextImpl;
import com.zurrtum.create.client.flywheel.impl.visualization.VisualManagerImpl;
import com.zurrtum.create.client.flywheel.impl.visualization.VisualizationManagerImpl;
import com.zurrtum.create.client.flywheel.impl.visualization.storage.BlockEntityStorage;
import com.zurrtum.create.client.flywheel.lib.visual.AbstractBlockEntityVisual;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.physics.Body;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;

/** Одна и та же мастерская в мире и на корабле: выглядеть она должна одинаково, что бы с кораблём ни делали. */
public class MachinesTest implements FabricClientGameTest {
	/** Угол мастерской. */
	private static final BlockPos YARD = new BlockPos(0, -54, 0);
	/** Где у неё крышки и что в ней трескается. */
	private static final List<BlockPos> LIDS = List.of(at(0, 1, 4), at(1, 1, 4), at(2, 1, 4), at(4, 1, 4), at(5, 1, 4), at(6, 1, 4), at(7, 1, 4));
	private static final List<String> CARTS = List.of("minecart", "hopper_minecart", "furnace_minecart", "chest_minecart", "tnt_minecart");
	private static final List<BlockPos> CRACKS = List.of(at(2, 1, 2), at(4, 1, 2), at(0, 1, 4), at(7, 1, 4), at(4, 1, 0));

	@Override
	public void runTest(ClientGameTestContext context) {
		context.runOnClient(client -> {
			client.options.hideGui = true;
			client.options.cloudStatus().set(CloudStatus.OFF);
		});
		try (TestSingleplayerContext game = context.worldBuilder().create()) {
			TestServerContext server = game.getServer();
			for (String command : List.of("gamerule minecraft:advance_time false", "gamerule minecraft:random_tick_speed 0", "gamerule minecraft:spawn_mobs false", "gamerule minecraft:command_block_output false",
					"weather clear", "gamemode spectator @a")) {
				server.runCommand(command);
			}
			Workshop here = new Workshop(context, server);
			here.view(0);
			here.fill(0, 0, 0, 8, 0, 6, "oak_planks");
			here.day(true);
			game.getClientWorld().waitForChunksRender();
			Picture bare = here.take("0-planks");
			here.furnish();
			Picture day = here.take("1-world-day");
			double machines = day.apart(bare);
			here.lids(true);
			Picture open = here.take("2-world-open");
			here.cracks(true);
			Picture cracked = here.take("3-world-cracks");
			here.cracks(false);
			here.lids(false);
			here.day(false);
			Picture night = here.take("4-world-night");
			say("мастерская занимает %.1f %% картинки, открытые крышки меняют %.2f, трещины %.2f", machines, open.apart(day), cracked.apart(open));

			double ashore = here.away(LIDS.getFirst());
			here.launch();
			double aboard = here.away(LIDS.getFirst());
			say("до сундука Flywheel насчитал %.3f блока в мире и %.3f на корабле", ashore, aboard);
			check(Math.abs(aboard - ashore) < 0.01, "на корабле Flywheel видит сундук в %.1f блоках вместо %.1f и обновит его крышку не каждый кадр", aboard, ashore);
			here.same("5-ship-night", night);
			here.day(true);
			here.same("6-ship-day", day);
			here.lids(true);
			here.same("7-ship-open", open);
			here.cracks(true);
			here.same("8-ship-cracks", cracked);
			here.cracks(false);
			here.lids(false);

			context.runOnClient(client -> client.reloadResourcePacks());
			context.waitFor(client -> client.getOverlay() == null, 1200);
			here.same("9-ship-reloaded", day);

			// дальше 256 блоков от прежнего места Flywheel начинает считать мир от нового
			here.view(1000);
			context.waitTicks(20);
			here.view(0);
			here.same("10-ship-back", day);
			here.day(false);
			here.same("11-ship-night-again", night);
			here.speed();

			here.land();
			here.same("12-landed-night", night);
			here.day(true);
			here.same("13-landed-day", day);
			check(here.worst < machines / 20, "с кораблём картинка меняется на %.2f %%, а сама мастерская — это %.1f %%", here.worst, machines);

			// как всё выглядит на накренившемся корабле, знает сама игра: Flywheel должен показать то же
			double apart = here.flywheel(false, "14-world-game").apart(here.flywheel(true, "15-world"));
			here.launch();
			here.tilt();
			double tilted = here.flywheel(false, "16-tilt-game").apart(here.flywheel(true, "17-tilt"));
			say("без Flywheel в мире картинка другая на %.2f %%, на накренившемся корабле — на %.2f %%", apart, tilted);
			check(tilted < apart + machines / 10, "на накренившемся корабле Flywheel рисует не то же, что игра: %.2f %% картинки", tilted);
		}
	}

	private static BlockPos at(int x, int y, int z) {
		return YARD.offset(x, y, z);
	}

	private static void say(String what, Object... values) {
		System.out.println("МЕХАНИЗМЫ: " + String.format(Locale.ROOT, what, values));
	}

	private static void check(boolean right, String problem, Object... values) {
		if (!right) {
			throw new AssertionError(String.format(Locale.ROOT, problem, values));
		}
	}

	private static final class Workshop {
		private final ClientGameTestContext context;
		private final TestServerContext server;
		private double worst;

		private Workshop(ClientGameTestContext context, TestServerContext server) {
			this.context = context;
			this.server = server;
		}

		/** Ставит игрока перед мастерской, в стольких блоках к востоку от обычного места. */
		private void view(int east) {
			server.runCommand(String.format(Locale.ROOT, "tp @a %.1f -49.5 11.5 180 32", 4.5 + east));
		}

		private void day(boolean on) {
			server.runCommand("time set " + (on ? 3000 : 18000));
		}

		private void fill(int x, int y, int z, int toX, int toY, int toZ, String block) {
			BlockPos from = at(x, y, z), to = at(toX, toY, toZ);
			server.runCommand("fill %d %d %d %d %d %d %s".formatted(from.getX(), from.getY(), from.getZ(), to.getX(), to.getY(), to.getZ(), block));
		}

		private void put(int x, int y, int z, String block) {
			fill(x, y, z, x, y, z, block);
		}

		private void furnish() {
			put(0, 1, 0, "create:mechanical_press[facing=south]");
			put(2, 1, 0, "create:mechanical_mixer");
			put(4, 1, 0, "create:gearbox[axis=y]");
			put(6, 1, 0, "create:encased_fan[facing=up]");
			put(8, 1, 0, "glowstone");
			put(0, 1, 2, "create:shaft[axis=y]");
			put(2, 1, 2, "create:cogwheel[axis=y]");
			put(4, 1, 2, "create:large_cogwheel[axis=y]");
			put(7, 1, 2, "create:millstone");
			put(8, 1, 2, "create:hand_crank[facing=up]");
			put(0, 1, 4, "chest[facing=south]");
			put(1, 1, 4, "trapped_chest[facing=south,type=right]");
			put(2, 1, 4, "trapped_chest[facing=south,type=left]");
			put(4, 1, 4, "copper_chest[facing=south]");
			put(5, 1, 4, "oxidized_copper_chest[facing=south]");
			put(6, 1, 4, "ender_chest[facing=south]");
			put(7, 1, 4, "shulker_box[facing=up]");
			put(8, 1, 4, "bell[attachment=floor,facing=south]");
			fill(0, 1, 6, 8, 1, 6, "rail[shape=east_west]");
			for (int i = 0; i < CARTS.size(); i++) {
				BlockPos rail = at(2 * i, 1, 6);
				server.runCommand(String.format(Locale.ROOT, "summon %s %.1f %d %.1f", CARTS.get(i), rail.getX() + 0.5, rail.getY(), rail.getZ() + 0.5));
			}
		}

		/** Поворачивает корабль сразу вокруг двух осей и останавливает всё, что на нём катится. */
		private void tilt() {
			body(body -> {
				body.setPinned(false);
				body.setGravity(0);
				body.setSpin(new Vec3(12, 18, 14));
			});
			context.waitTicks(20);
			body(body -> body.setPinned(true));
			server.runCommand("tick freeze");
		}

		private void body(Consumer<Body> what) {
			server.runOnServer(minecraft -> what.accept(Construct.all(minecraft.overworld()).getFirst().body()));
		}

		/** Снимок, где механизмы рисует Flywheel или сама игра. */
		private Picture flywheel(boolean on, String name) {
			context.runOnClient(client -> {
				try {
					Field settings = FabricFlwConfig.class.getDeclaredField("client");
					settings.setAccessible(true);
					((CClient) settings.get(FabricFlwConfig.INSTANCE)).backend.set(on ? "DEFAULT" : "OFF");
				} catch (ReflectiveOperationException other) {
					throw new AssertionError(other);
				}
				client.levelRenderer.allChanged();
			});
			context.waitTicks(40);
			return take(name);
		}

		private Picture take(String name) {
			context.waitTicks(30);
			return Picture.take(context, "create-" + name);
		}

		private void same(String name, Picture world) {
			double apart = take(name).apart(world);
			worst = Math.max(worst, apart);
			say("%s: не так, как в мире, %.2f %%", name, apart);
		}

		/** Сколько, по мнению Flywheel, от глаза до этого механизма: чем дальше, тем реже он его обновляет. */
		@SuppressWarnings("unchecked")
		private double away(BlockPos machine) {
			context.waitTicks(20);
			return context.computeOnClient(client -> {
				VisualizationManagerImpl flywheel = VisualizationManagerImpl.get(client.level);
				if (flywheel == null) {
					// под шейдер-паком он выключен: механизмы рисует сама игра
					return 0.0;
				}
				BlockEntityStorage storage = ((VisualManagerImpl<BlockEntity, BlockEntityStorage>) flywheel.blockEntities()).getStorage();
				double[] asked = new double[1];
				((AbstractBlockEntityVisual<?>) storage.visualAtPos(now(client.level, machine).asLong())).doDistanceLimitThisFrame(new DynamicVisualContextImpl(client.gameRenderer.getMainCamera(),
						new FrustumIntersection(), 1, apart -> {
					asked[0] = apart;
					return true;
				}));
				return Math.sqrt(asked[0]);
			});
		}

		/** Клетка мастерской там, где она сейчас: в мире или во дворе. */
		private static BlockPos now(Level level, BlockPos cell) {
			List<Construct> ships = Construct.all(level);
			return ships.isEmpty() ? cell : BlockPos.containing(ships.getFirst().toYard(Vec3.atCenterOf(cell)));
		}

		private void lids(boolean open) {
			server.runOnServer(minecraft -> {
				ServerLevel level = minecraft.overworld();
				for (BlockPos lid : LIDS) {
					BlockPos cell = now(level, lid);
					level.blockEvent(cell, level.getBlockState(cell).getBlock(), 1, open ? 1 : 0);
				}
			});
		}

		private void cracks(boolean on) {
			context.runOnClient(client -> {
				for (int i = 0; i < CRACKS.size(); i++) {
					client.level.destroyBlockProgress(1000 + i, now(client.level, CRACKS.get(i)), on ? 7 : -1);
				}
			});
		}

		private void launch() {
			server.runOnServer(minecraft -> {
				try {
					Construct.launch(minecraft.overworld(), YARD).body().setPinned(true);
				} catch (AssemblyException refused) {
					throw new AssertionError(refused.reason().getString());
				}
			});
			context.waitFor(client -> !Construct.all(client.level).isEmpty());
		}

		private void land() {
			server.runOnServer(minecraft -> {
				try {
					Construct.all(minecraft.overworld()).getFirst().land();
				} catch (AssemblyException refused) {
					throw new AssertionError(refused.reason().getString());
				}
			});
			context.waitFor(client -> Construct.all(client.level).isEmpty());
		}

		/** Чего стоит механизму узнать свой свет, если спросить, как Flywheel, из чужого потока. */
		private void speed() {
			long took = context.computeOnClient(client -> {
				BlockPos cog = now(client.level, CRACKS.getFirst());
				long[] spent = {0};
				Thread worker = new Thread(() -> {
					for (int round = 0; round < 5; round++) {
						long start = System.nanoTime();
						for (int i = 0; i < 2000; i++) {
							LevelRenderer.getLightColor(client.level, cog);
						}
						spent[0] = (System.nanoTime() - start) / 2000;
					}
				});
				worker.start();
				try {
					worker.join();
				} catch (InterruptedException stop) {
					throw new AssertionError(stop);
				}
				return spent[0];
			});
			say("свет для одного механизма — %d нс", took);
		}
	}
}
