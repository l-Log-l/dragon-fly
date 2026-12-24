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
import java.util.stream.Stream;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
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
					for (BlockPos pos : BlockPos.betweenClosed(zero.offset(-3, -3, -3), zero.offset(3, 3, 3))) {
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
					for (BlockPos pos : BlockPos.betweenClosed(construct.zero.offset(-2, -2, -2), construct.zero.offset(2, 2, 2))) {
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
				for (BlockPos pos : BlockPos.betweenClosed(zero.offset(-3, -3, -3), zero.offset(3, 3, 3))) {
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
