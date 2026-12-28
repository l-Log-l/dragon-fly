package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.assemble;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.guest;
import static dev.dragonfly.gametest.Shipyard.leave;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.near;
import static dev.dragonfly.gametest.Shipyard.open;

import dev.dragonfly.Tuning;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.settings.Setting;
import dev.dragonfly.construct.Assembly;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.gametest.mixin.GameTestHelperAccessor;
import dev.dragonfly.settings.Clerk;
import dev.dragonfly.settings.Entry;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestListener;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Настройки мира действуют сразу, на всех и так, как написано. У каждой — своя пачка: остальным проверкам чужое тяготение ни к чему. */
public class SettingsTest {
	/** Меняет настройку, а после проверки, чем бы та ни кончилась, возвращает обычную. */
	private static <T> void set(GameTestHelper test, Setting<T> setting, T value) {
		MinecraftServer server = test.getLevel().getServer();
		Clerk.set(server, setting, value);
		((GameTestHelperAccessor) test).dragonfly$info().addListener(new GameTestListener() {
			@Override
			public void testStructureLoaded(GameTestInfo info) {
			}

			@Override
			public void testPassed(GameTestInfo info, GameTestRunner runner) {
				Clerk.set(server, setting, setting.usual());
			}

			@Override
			public void testFailed(GameTestInfo info, GameTestRunner runner) {
				testPassed(info, runner);
			}

			@Override
			public void testAddedForRerun(GameTestInfo original, GameTestInfo copy, GameTestRunner runner) {
			}
		});
	}

	private static String refused(GameTestHelper test, int x, int y, int z) {
		try {
			Shipyard.adopt(test, Assembly.launch(test.getLevel(), test.absolutePos(new BlockPos(x, y, z)), null));
			return "собрано";
		} catch (AssemblyException why) {
			String key = ((TranslatableContents) why.reason().getContents()).getKey();
			return key.substring(key.lastIndexOf('.') + 1);
		}
	}

	/** Остановленные висят, где застало, хоть и летели, а отпущенные летят дальше с той же скоростью. Сесть можно и в остановленном мире. */
	@GameTest(structure = WIDE, environment = "dragonfly-test:stopped", maxTicks = 300)
	public void stopped_constructs_wait(GameTestHelper test) {
		open(test);
		fill(test, 4, 5, 4, 6, 5, 6, Blocks.OAK_PLANKS);
		ServerConstruct ship = assemble(test, 4, 5, 4, 6, 5, 6);
		Vec3[] was = {null, null};
		live(test, ship, t -> {
			ServerConstructs all = ServerConstructs.of(test.getLevel());
			if (t == 2) {
				all.launch(ship, new Vec3(4, 6, 0), Vec3.ZERO);
			} else if (t == 6) {
				check(test, ship.velocity().length() > 5, "не полетела");
				set(test, Tuning.MOVE, false);
			} else if (t == 10) {
				was[0] = ship.toWorld(0, 0, 0);
				was[1] = ship.velocity();
			} else if (t > 10 && t <= 50) {
				check(test, ship.toWorld(0, 0, 0).equals(was[0]), "сдвинулась, хотя все стоят");
				if (t == 50) {
					Clerk.set(test.getLevel().getServer(), Tuning.MOVE, true);
				}
			} else if (t == 54) {
				near(test, "вперёд, как летела", 4, ship.velocity().x, 0.05);
				near(test, "вверх, минус тяготение за тики на ходу", was[1].y, ship.velocity().y, 9.81 * 0.05 * 4.1);
				check(test, ship.toWorld(0, 0, 0).x > was[0].x + 0.3, "не тронулась");
				all.launch(ship, Vec3.ZERO, Vec3.ZERO);
			} else if (t == 60) {
				Clerk.set(test.getLevel().getServer(), Tuning.MOVE, false);
			} else if (t == 64) {
				try {
					all.land(ship, null);
				} catch (AssemblyException why) {
					throw test.assertionException(why.reason());
				}
			} else if (t > 64 && !all.all().contains(ship)) {
				test.succeed();
			}
		});
	}

	/** В невесомости висит, а при тройном тяготении падает втрое быстрее, чем обычно. */
	@GameTest(structure = WIDE, environment = "dragonfly-test:heavy", maxTicks = 100)
	public void gravity_is_what_you_say(GameTestHelper test) {
		open(test);
		fill(test, 12, 6, 12, 13, 6, 13, Blocks.OAK_PLANKS);
		set(test, Tuning.GRAVITY, 0);
		ServerConstruct ship = assemble(test, 12, 6, 12, 13, 6, 13);
		double[] high = {0};
		live(test, ship, t -> {
			if (t == 2) {
				high[0] = ship.frame().y;
			} else if (t == 20) {
				near(test, "висит", high[0], ship.frame().y, 1e-3);
				Clerk.set(test.getLevel().getServer(), Tuning.GRAVITY, 300);
			} else if (t == 27) {
				// приказ доходит со следующим шагом
				near(test, "падает", -3 * 9.81 * 0.05 * 6, ship.velocity().y, 3 * 9.81 * 0.05 * 1.1);
				test.succeed();
			}
		});
	}

	/** Больше предела не собрать, а запрет строить слышит и редстоун. */
	@GameTest(environment = "dragonfly-test:crowded", maxTicks = 100)
	public void limits_are_told_and_kept(GameTestHelper test) {
		fill(test, 1, 2, 1, 2, 2, 2, Blocks.OAK_PLANKS);
		fill(test, 5, 2, 5, 6, 2, 6, Blocks.OAK_PLANKS);
		assemble(test, 1, 2, 1, 2, 2, 2);
		set(test, Tuning.MOST_CONSTRUCTS, 1);
		check(test, "too_many_constructs".equals(refused(test, 5, 2, 5)), "лишняя собрана");
		set(test, Tuning.MOST_CONSTRUCTS, 0);
		set(test, Tuning.MOST_BLOCKS, 3);
		check(test, "too_many".equals(refused(test, 5, 2, 5)), "великоватая собрана");
		set(test, Tuning.MOST_BLOCKS, 4);
		set(test, Tuning.BUILDERS, Tuning.Who.OPERATORS);
		ServerPlayer player = guest(test, GameType.SURVIVAL);
		try {
			check(test, !Clerk.may(player, Permissions.COMMANDS_GAMEMASTER), "у гостя права оператора");
			for (ServerPlayer who : new ServerPlayer[] {player, null}) {
				boolean allowed = true;
				try {
					Assembly.allow(who);
				} catch (AssemblyException refused) {
					allowed = false;
				}
				check(test, !allowed, "строит %s", who == null ? "редстоун" : "гость");
			}
		} finally {
			leave(player);
		}
		check(test, "собрано".equals(refused(test, 5, 2, 5)), "ровно по пределу не собрано");
		test.succeed();
	}

	/** Правило игры и настройка — одно и то же, с какой стороны её ни меняй, а негодное не проходит ни словами, ни числом. */
	@GameTest(environment = "dragonfly-test:crowded")
	public void a_world_setting_is_a_game_rule(GameTestHelper test) {
		MinecraftServer server = test.getLevel().getServer();
		Entry<Integer> gravity = (Entry<Integer>) Tuning.GRAVITY;
		int[] heard = {0};
		Tuning.GRAVITY.then(now -> heard[0]++);
		set(test, Tuning.GRAVITY, 120);
		check(test, test.getLevel().getGameRules().get(gravity.rule) == 120 && Tuning.GRAVITY.get() == 120 && heard[0] == 1, "правило игры не сменилось");
		server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "gamerule dragonfly:construct_gravity 80");
		check(test, Tuning.GRAVITY.get() == 80 && heard[0] == 2, "команду настройка не услышала");
		check(test, !Clerk.set(server, gravity, "сильное") && Tuning.GRAVITY.get() == 80, "принята чепуха");
		check(test, Clerk.set(server, gravity, "100000") && Tuning.GRAVITY.get() == 300, "предел не удержал");
		test.succeed();
	}
}
