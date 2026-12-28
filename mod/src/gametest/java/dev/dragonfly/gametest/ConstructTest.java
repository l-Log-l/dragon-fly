package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.assemble;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.floor;
import static dev.dragonfly.gametest.Shipyard.inYard;
import static dev.dragonfly.gametest.Shipyard.launch;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.near;
import static dev.dragonfly.gametest.Shipyard.scrap;
import static dev.dragonfly.gametest.Shipyard.steer;

import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.engine.Engines;
import dev.dragonfly.yard.Yard;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Конструкции в настоящем мире Minecraft, без окна. */
public class ConstructTest {
	/** Все наши вставки в код игры встают на место, даже в тех классах, до которых проверки не доходят. */
	@GameTest
	public void every_mixin_fits(GameTestHelper test) {
		List<String> missing = Fit.missing("dragonfly.mixins.json");
		check(test, missing.isEmpty(), "не встали на место: %s", missing);
		test.succeed();
	}

	/** Моды спрашивают о кораблях и из своих потоков: ответ тот же, а что корабли тем временем летают, рождаются и гибнут, им не мешает. */
	@GameTest(maxTicks = 100, skyAccess = true)
	public void any_thread_may_ask_about_ships(GameTestHelper test) {
		fill(test, 2, 3, 2, 4, 3, 5, Blocks.OAK_PLANKS);
		ServerConstruct ship = launch(test, 3, 3, 3);
		ServerLevel level = test.getLevel();
		Vec3 aboard = Vec3.atCenterOf(inYard(test, ship, 4, 3, 5)), ashore = test.absoluteVec(new Vec3(3, 6, 3));
		AtomicBoolean over = new AtomicBoolean();
		List<CompletableFuture<Integer>> strangers = Stream.generate(() -> CompletableFuture.supplyAsync(() -> {
			int asked = 0;
			for (; !over.get(); asked++) {
				Constructs<?> constructs = Constructs.of(level);
				Vec3 world = Constructs.toWorld(level, aboard);
				AABB around = new AABB(world, world).inflate(asked % 40);
				constructs.near(around).forEach(one -> one.toYard(world));
				constructs.over(world.x, world.z).forEach(one -> one.toYard(world));
				constructs.about(world.x, world.y, world.z).forEach(one -> one.toYard(world));
			}
			return asked;
		}, task -> new Thread(task, "stranger").start())).limit(3).toList();
		live(test, ship, t -> {
			if (t < 40) {
				steer(test, ship, new Vec3(0, t < 20 ? 0.5 : -0.5, 0), new Vec3(1, 2, 3));
			} else if (t == 40) {
				over.set(true);
				strangers.forEach(one -> check(test, one.join() > 100, "чужой поток спросил всего %d раз", one.join()));
				Vec3 world = ship.toWorld(aboard);
				AABB around = new AABB(world, world).inflate(3);
				Constructs<?> constructs = Constructs.of(level);
				List<?> near = constructs.near(around);
				CompletableFuture.runAsync(() -> {
					check(test, near.equals(constructs.near(around)), "рядом %s, а чужой поток видит %s", near, constructs.near(around));
					check(test, constructs.over(world.x, world.z).contains(ship) && constructs.about(world.x, world.y, world.z).contains(ship), "корабля чужой поток не видит");
					check(test, Constructs.at(level, BlockPos.containing(aboard)) == ship, "чей это блок, чужой поток не знает");
					near(test, "расстояние от палубы до земли", world.distanceTo(ashore), aboard.distanceTo(ashore), 1e-6);
				}, task -> new Thread(task, "stranger").start()).join();
				test.succeed();
			}
		});
	}

	/** Чётная клетка остаётся чётной: иначе при сборке все шестерни Create разом повернулись бы на ползуба. А секций у корабля всё равно столько, сколько надо. */
	@GameTest(maxTicks = 40)
	public void an_even_place_stays_even(GameTestHelper test) {
		ServerConstruct last = null;
		for (int i = 0; i < 8; i++) {
			int x = 1 + (i & 1), y = 3 + (i >> 1 & 1), z = 1 + (i >> 2);
			fill(test, x, y, z, x + 2, y + i % 3, z + 1, Blocks.OAK_PLANKS);
			BlockPos world = test.absolutePos(new BlockPos(x, y, z));
			last = launch(test, x, y, z);
			BlockPos off = BlockPos.containing(last.toYard(Vec3.atCenterOf(world))).subtract(world);
			check(test, ((off.getX() | off.getY() | off.getZ()) & 1) == 0, "корабль %d: клетка переехала на %s", i, off);
			AABB box = last.box();
			check(test, Mth.floor(box.minX) >> 4 == Mth.ceil(box.maxX) - 1 >> 4 && Mth.floor(box.minY) >> 4 == Mth.ceil(box.maxY) - 1 >> 4 && Mth.floor(box.minZ) >> 4 == Mth.ceil(box.maxZ) - 1 >> 4,
					"корабль %d: в одну секцию не поместился, %s", i, box);
			scrap(last);
		}
		test.succeed();
	}

	/** Пока фоновые потоки строят мир, корабль рождается так же быстро: сервер их не ждёт. */
	@GameTest(maxTicks = 40)
	public void a_construct_is_born_at_once_however_busy_the_game_is(GameTestHelper test) {
		fill(test, 1, 3, 1, 6, 3, 6, Blocks.OAK_PLANKS);
		test.setBlock(3, 4, 3, Blocks.GLOWSTONE);
		CountDownLatch busy = new CountDownLatch(1);
		for (int i = 0; i < 4 * Runtime.getRuntime().availableProcessors(); i++) {
			Util.backgroundExecutor().execute(() -> {
				try {
					busy.await(2, TimeUnit.SECONDS);
				} catch (InterruptedException stop) {
					Thread.currentThread().interrupt();
				}
			});
		}
		long start = System.nanoTime();
		ServerConstruct ship = assemble(test, 1, 3, 1, 6, 4, 6);
		double time = (System.nanoTime() - start) / 1e6;
		busy.countDown();
		live(test, ship, t -> {
			if (t == 5) {
				check(test, time < 500, "сборка заняла %.0f мс", time);
				int light = test.getLevel().getBrightness(LightLayer.BLOCK, inYard(test, ship, 3, 5, 3));
				check(test, light == 14, "над светокамнем светло на %d", light);
				test.succeed();
			}
		});
	}

	/** Чем быстрее корабль, тем больше мира вокруг ему нужно. Кроме него, просить этот мир некому: здесь загружен один чанк. */
	@GameTest(maxTicks = 300)
	public void a_ship_asks_for_the_world_it_needs(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		BlockPos at = new BlockPos(0, 10, 5000);
		ChunkPos chunk = new ChunkPos(test.absolutePos(at));
		level.setChunkForced(chunk.x, chunk.z, true);
		ServerConstruct[] ship = {null};
		Shipyard.play(test, t -> {
			if (ship[0] != null) {
				steer(test, ship[0], new Vec3(0, 700, 0), Vec3.ZERO);
				if (ship[0].bounds().minY > test.absolutePos(at).getY() + 200) {
					level.setChunkForced(chunk.x, chunk.z, false);
					test.succeed();
				}
			} else if (level.isPositionEntityTicking(test.absolutePos(at))) {
				test.setBlock(at, Blocks.OAK_PLANKS);
				ship[0] = launch(test, at.getX(), at.getY(), at.getZ());
			}
		});
	}

	/** Толкнуть можно и в тот же тик, что собрали: движок узнает о теле позже, но ни броска, ни удара не потеряет. */
	@GameTest(maxTicks = 60, structure = WIDE)
	public void a_push_in_the_tick_of_assembly_counts(GameTestHelper test) {
		Shipyard.open(test);
		fill(test, 4, 3, 4, 6, 3, 6, Blocks.STONE);
		fill(test, 14, 3, 14, 16, 3, 16, Blocks.STONE);
		ServerConstruct thrown = assemble(test, 4, 3, 4, 6, 3, 6), hit = assemble(test, 14, 3, 14, 16, 3, 16);
		ServerConstructs constructs = ServerConstructs.of(test.getLevel());
		constructs.launch(thrown, new Vec3(0, 12, 0), Vec3.ZERO);
		// 9 м³ камня
		constructs.strike(hit, new Vec3(0, 9 * 2700 * 12, 0), Vec3.atCenterOf(test.absolutePos(new BlockPos(15, 3, 15))));
		live(test, thrown, t -> {
			if (t == 3) {
				check(test, thrown.velocity().y > 8, "бросок пропал: %s", thrown.velocity());
				check(test, hit.velocity().y > 8 && hit.velocity().y < 16, "удар пропал: %s при массе %s", hit.velocity(), hit.mass());
				test.succeed();
			}
		});
	}

	/** Блоки уезжают во двор с содержимым, на полу ничего не выпало, тело падает, ложится и засыпает. */
	@GameTest(maxTicks = 200)
	public void a_construct_is_born_falls_and_sleeps(GameTestHelper test) {
		floor(test);
		fill(test, 2, 4, 2, 4, 4, 4, Blocks.OAK_PLANKS);
		test.setBlock(3, 5, 3, Blocks.CHEST);
		test.getBlockEntity(new BlockPos(3, 5, 3), BaseContainerBlockEntity.class).setItem(5, new ItemStack(Items.DIAMOND, 7));
		test.setBlock(2, 5, 2, Blocks.TORCH);
		ServerConstruct construct = assemble(test, 2, 4, 2, 4, 5, 4);
		Vec3[] start = {null};
		test.startSequence()
				.thenWaitUntil(() -> test.assertTrue(construct.box().getYsize() > 0, Component.literal("ещё не собрана")))
				.thenExecute(() -> {
					start[0] = construct.bounds().getMinPosition();
					test.assertBlockPresent(Blocks.AIR, 3, 5, 3);
					test.assertBlockPresent(Blocks.AIR, 2, 4, 2);
					test.assertTrue(construct.box().getSize() == new AABB(0, 0, 0, 3, 2, 3).getSize(), Component.literal("размер " + construct.box()));
					BlockPos zero = construct.zero;
					test.assertTrue(Yard.contains(zero) && Constructs.at(test.getLevel(), zero) == construct, Component.literal("место во дворе"));
					int chests = 0, torches = 0;
					for (BlockPos pos : Shipyard.cells(construct)) {
						if (test.getLevel().getBlockEntity(pos) instanceof BaseContainerBlockEntity chest) {
							chests += chest.getItem(5).is(Items.DIAMOND) && chest.getItem(5).getCount() == 7 ? 1 : 0;
						}
						torches += test.getLevel().getBlockState(pos).is(Blocks.TORCH) ? 1 : 0;
					}
					test.assertTrue(chests == 1 && torches == 1, Component.literal("сундуков с алмазами %d, факелов %d".formatted(chests, torches)));
					test.assertItemEntityNotPresent(Items.TORCH);
				})
				.thenWaitUntil(() -> test.assertTrue(construct.asleep(), Component.literal("не спит: " + construct.velocity())))
				.thenExecute(() -> {
					Vec3 now = construct.bounds().getMinPosition();
					near(test, "лежит на полу", test.absolutePos(BlockPos.ZERO).getY() + 1, now.y, 0.02);
					near(test, "не уехала", 0, now.subtract(start[0]).horizontalDistance(), 0.02);
				})
				.thenSucceed();
	}

	/** Блоки на конструкции живут: воронка пересыпает, отложенный тик красного камня доходит. */
	@GameTest(maxTicks = 200)
	public void blocks_on_a_construct_tick(GameTestHelper test) {
		floor(test);
		fill(test, 2, 2, 2, 5, 2, 2, Blocks.STONE);
		test.setBlock(2, 3, 2, Blocks.CHEST);
		test.setBlock(2, 4, 2, Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.DOWN));
		test.getBlockEntity(new BlockPos(2, 4, 2), BaseContainerBlockEntity.class).setItem(0, new ItemStack(Items.COAL, 5));
		test.setBlock(4, 3, 2, Blocks.STONE_BUTTON.defaultBlockState().setValue(net.minecraft.world.level.block.ButtonBlock.FACE,
				net.minecraft.world.level.block.state.properties.AttachFace.FLOOR));
		test.setBlock(5, 3, 2, Blocks.REDSTONE_LAMP);
		test.pressButton(4, 3, 2);
		ServerConstruct construct = assemble(test, 2, 2, 2, 5, 4, 2);
		BlockPos chest = inYard(test, construct, 2, 3, 2), button = inYard(test, construct, 4, 3, 2), lamp = inYard(test, construct, 5, 3, 2);
		test.startSequence()
				.thenWaitUntil(() -> test.assertTrue(construct.box().getYsize() > 0, Component.literal("ещё не собрана")))
				.thenExecute(() -> {
					test.assertTrue(test.getLevel().getBlockState(button).getValue(net.minecraft.world.level.block.ButtonBlock.POWERED), Component.literal("кнопка нажата"));
					test.assertTrue(test.getLevel().getBlockState(lamp).getValue(net.minecraft.world.level.block.RedstoneLampBlock.LIT), Component.literal("лампа горит"));
				})
				.thenWaitUntil(() -> {
					var there = (BaseContainerBlockEntity) test.getLevel().getBlockEntity(chest);
					test.assertTrue(there != null && there.getItem(0).is(Items.COAL) && there.getItem(0).getCount() == 5, Component.literal("воронка не пересыпала"));
					test.assertTrue(!test.getLevel().getBlockState(button).getValue(net.minecraft.world.level.block.ButtonBlock.POWERED), Component.literal("кнопка не отжалась"));
					test.assertTrue(!test.getLevel().getBlockState(lamp).getValue(net.minecraft.world.level.block.RedstoneLampBlock.LIT), Component.literal("лампа не погасла"));
				})
				.thenSucceed();
	}

	/** Сломали все блоки — конструкции больше нет, место и чанки свободны. */
	@GameTest(maxTicks = 100)
	public void a_construct_without_blocks_is_gone(GameTestHelper test) {
		floor(test);
		fill(test, 3, 3, 3, 4, 3, 3, Blocks.STONE);
		ServerConstruct construct = assemble(test, 3, 3, 3, 4, 3, 3);
		test.startSequence()
				.thenWaitUntil(() -> test.assertTrue(construct.box().getYsize() > 0, Component.literal("ещё не собрана")))
				.thenExecuteAfter(5, () -> {
					for (BlockPos pos : Shipyard.cells(construct)) {
						test.getLevel().destroyBlock(pos, false);
					}
				})
				.thenExecuteAfter(2, () -> {
					test.assertTrue(ServerConstructs.of(test.getLevel()).get(construct.id) == null, Component.literal("ещё жива"));
					Construct there = Constructs.at(test.getLevel(), construct.zero);
					test.assertTrue(there == null, Component.literal("место занято"));
				})
				.thenSucceed();
	}

	/** От исчезнувшей конструкции на диске не остаётся ни блоков, ни существ, ни дел жителей. */
	@GameTest(maxTicks = 400)
	public void a_dead_construct_leaves_no_files(GameTestHelper test) {
		floor(test);
		fill(test, 2, 1, 2, 4, 1, 4, Blocks.OAK_PLANKS);
		test.setBlock(3, 2, 3, Blocks.LECTERN);
		ItemFrame frame = new ItemFrame(test.getLevel(), test.absolutePos(new BlockPos(2, 2, 2)), Direction.UP);
		test.getLevel().addFreshEntity(frame);
		ServerConstruct construct = assemble(test, 2, 1, 2, 4, 2, 4);
		BlockPos zero = construct.zero;
		int[] tick = {0};
		test.onEachTick(() -> {
			if (++tick[0] == 5) {
				test.getLevel().save(null, true, false);
				check(test, files(test, zero).equals(List.of("region", "entities", "poi")), "на диске только %s", files(test, zero));
				frame.discard();
				for (BlockPos pos : Shipyard.cells(construct)) {
					test.getLevel().setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
				}
			} else if (tick[0] == 8) {
				check(test, ServerConstructs.of(test.getLevel()).get(construct.id) == null, "конструкция без блоков ещё жива");
			} else if (tick[0] > 8 && files(test, zero).isEmpty()) {
				// запись мира не ждёт стёртого
				test.getLevel().save(null, true, false);
				check(test, files(test, zero).isEmpty(), "файлы появились снова: %s", files(test, zero));
				test.succeed();
			}
		});
	}

	/** В каких папках лежит регион, где стояла конструкция. */
	private static List<String> files(GameTestHelper test, BlockPos zero) {
		Path folder = DimensionType.getStorageFolder(test.getLevel().dimension(), test.getLevel().getServer().getWorldPath(LevelResource.ROOT));
		return Stream.of("region", "entities", "poi").filter(kind -> Files.exists(folder.resolve(kind).resolve("r.%d.%d.mca".formatted(zero.getX() >> 9, zero.getZ() >> 9)))).toList();
	}

	/** {@code /dragonengine reloadbuild}: движок собирается заново и меняется под летящим кораблём, а тот этого не замечает. */
	@GameTest(maxTicks = 100000, structure = WIDE)
	public void the_engine_is_replaced_in_flight(GameTestHelper test) {
		if (!Engines.canBuild()) {
			// готовый мод: исходников рядом нет, собирать не из чего
			test.succeed();
			return;
		}
		fill(test, 10, 4, 10, 13, 4, 13, Blocks.OAK_PLANKS);
		ServerConstruct ship = launch(test, 10, 4, 10);
		MinecraftServer server = test.getLevel().getServer();
		String before = Engines.about();
		int[] changed = {0};
		double[] mass = {0};
		Vec3[] was = {null};
		live(test, ship, t -> {
			if (t == 5) {
				mass[0] = ship.mass();
				server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "dragonengine reloadbuild");
			}
			if (changed[0] == 0 && t > 5) {
				steer(test, ship, Vec3.ZERO, new Vec3(0, 0.5, 0));
				if (Engines.about().equals(before)) {
					pause();
				} else {
					changed[0] = t;
				}
			} else if (changed[0] > 0) {
				steer(test, ship, new Vec3(1, 0, 0), new Vec3(0, 0.5, 0));
				if (t > changed[0] + 2) {
					near(test, "ход за тик", 0.05, ship.toWorld(ship.box().getCenter().add(Vec3.atLowerCornerOf(ship.zero))).x - was[0].x, 0.002);
				}
				if (t == changed[0] + 30) {
					check(test, ship.mass() == mass[0] && ServerConstructs.of(test.getLevel()).get(ship.id) == ship, "корабль подменён или потерял блоки");
					test.succeed();
				}
			} else {
				steer(test, ship, Vec3.ZERO, Vec3.ZERO);
			}
			was[0] = ship.toWorld(ship.box().getCenter().add(Vec3.atLowerCornerOf(ship.zero)));
		});
	}

	/** Сервер проверок не ждёт конца тика, а сборка идёт секунды. */
	private static void pause() {
		try {
			Thread.sleep(20);
		} catch (InterruptedException stopped) {
			Thread.currentThread().interrupt();
		}
	}
}
