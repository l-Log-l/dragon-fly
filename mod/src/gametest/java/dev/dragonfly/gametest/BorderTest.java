package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.assemble;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.guest;
import static dev.dragonfly.gametest.Shipyard.inYard;
import static dev.dragonfly.gametest.Shipyard.leave;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.near;
import static dev.dragonfly.gametest.Shipyard.open;
import static dev.dragonfly.gametest.Shipyard.steer;

import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.construct.Assembly;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Attached;
import dev.dragonfly.gametest.mixin.GameTestHelperAccessor;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestListener;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Края мира: граница по сторонам и пустота внизу. */
public class BorderTest {
	/** Граница — стена. Собрать и посадить за ней нельзя, а сдвинется она — никого не толкнёт, но и тронуть оставшееся снаружи не даст. */
	@GameTest(structure = WIDE, environment = "dragonfly-test:border", maxTicks = 200)
	public void nothing_leaves_through_the_border(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		int wall = test.absolutePos(new BlockPos(16, 0, 0)).getX();
		wall(test, wall);
		fill(test, 17, 2, 12, 18, 2, 13, Blocks.OAK_PLANKS);
		check(test, "beyond".equals(refusal(() -> Assembly.launch(level, test.absolutePos(new BlockPos(17, 2, 12)), null))), "за границей собрано");
		check(test, "beyond".equals(refusal(() -> Assembly.assemble(level, Assembly.box(level, test.absolutePos(new BlockPos(15, 2, 12)), test.absolutePos(new BlockPos(18, 2, 13)))))),
				"по обе стороны границы собрано");
		fill(test, 4, 3, 4, 8, 3, 7, Blocks.IRON_BLOCK);
		ServerConstruct deck = assemble(test, 4, 3, 4, 8, 3, 7);
		BlockPos prow = inYard(test, deck, 8, 3, 5), stern = inYard(test, deck, 4, 3, 5);
		ServerPlayer[] player = {null};
		double[] stood = {0};
		live(test, deck, t -> {
			double front = deck.bounds().maxX;
			check(test, front < wall + 0.02, "вышел за границу на %.3f", front - wall);
			if (t < 60) {
				// вдоль стены его ничто не держит
				steer(test, deck, new Vec3(6, 0, 1), Vec3.ZERO);
			} else if (t < 110) {
				steer(test, deck, Vec3.ZERO, Vec3.ZERO);
			}
			if (t == 50) {
				near(test, "у стены", wall, front, 0.05);
				near(test, "вдоль стены", 1, deck.velocity().z, 0.05);
			} else if (t == 65) {
				stood[0] = deck.bounds().maxX;
				wall(test, wall - 3);
				player[0] = guest(test, GameType.CREATIVE);
			} else if (t == 100) {
				near(test, "стена толкнула", stood[0], deck.bounds().maxX, 0.02);
				check(test, level.mayInteract(player[0], stern), "корма внутри, а трогать её нельзя");
				check(test, !level.mayInteract(player[0], prow), "нос за границей, а трогать его можно");
				leave(player[0]);
				check(test, "no_space".equals(refusal(() -> ServerConstructs.of(level).land(deck, null))), "посажен за границу");
				test.succeed();
			}
		});
	}

	/** Восточная стена встаёт сюда, а после проверки, чем бы та ни кончилась, — на прежнее место. */
	private static void wall(GameTestHelper test, int x) {
		WorldBorder border = test.getLevel().getWorldBorder();
		border.setSize(4000);
		border.setCenter(x - 2000, test.absolutePos(BlockPos.ZERO).getZ());
		((GameTestHelperAccessor) test).dragonfly$info().addListener(new GameTestListener() {
			@Override
			public void testStructureLoaded(GameTestInfo info) {
			}

			@Override
			public void testPassed(GameTestInfo info, GameTestRunner runner) {
				border.setCenter(0, 0);
				border.setSize(WorldBorder.MAX_SIZE);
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

	private interface Attempt {
		void run() throws AssemblyException;
	}

	/** Почему отказано; пусто — не отказано. */
	private static String refusal(Attempt attempt) {
		try {
			attempt.run();
			return "";
		} catch (AssemblyException refused) {
			return refused.reason().getContents() instanceof TranslatableContents text ? text.getKey().substring(text.getKey().lastIndexOf('.') + 1) : "?";
		}
	}

	/** Корабль, упавший под мир, пропадает со всем, что в нём было и на нём висело, как пропадают там и вещи. */
	@GameTest(maxTicks = 120)
	public void the_void_takes_a_ship_whole(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 2, 3, 2, 5, 3, 5, Blocks.STONE);
		test.setBlock(3, 4, 3, Blocks.CHEST);
		test.getBlockEntity(new BlockPos(3, 4, 3), ChestBlockEntity.class).setItem(0, new ItemStack(Items.DIAMOND, 5));
		ItemFrame frame = new ItemFrame(level, test.absolutePos(new BlockPos(4, 4, 4)), Direction.UP);
		level.addFreshEntity(frame);
		// шахта до самого дна
		for (BlockPos pos : BlockPos.betweenClosed(test.absolutePos(new BlockPos(1, 2, 1)), test.absolutePos(new BlockPos(6, 0, 6)).atY(level.getMinY()))) {
			level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
		}
		ServerConstruct ship = assemble(test, 2, 3, 2, 5, 4, 5);
		BlockPos chest = inYard(test, ship, 3, 4, 3);
		live(test, ship, t -> {
			boolean lost = ServerConstructs.of(level).get(ship.id) == null;
			if (t == 2) {
				check(test, level.getBlockState(chest).is(Blocks.CHEST), "сундук не доехал");
			} else if (t > 2 && t < 40 && !lost) {
				steer(test, ship, new Vec3(0, -100, 0), Vec3.ZERO);
			} else if (t == 60) {
				check(test, lost, "корабль всё ещё падает на высоте %.0f", ship.bounds().maxY);
				check(test, level.getBlockState(chest).isAir(), "во дворе остался %s", level.getBlockState(chest));
				AABB yard = new AABB(chest).inflate(16);
				List<Entity> left = Attached.within(level, yard).stream().filter(entity -> entity instanceof ItemFrame || entity instanceof ItemEntity).toList();
				check(test, left.isEmpty(), "остались %s", left);
				check(test, level.getEntitiesOfClass(ItemEntity.class, test.getBounds().inflate(8), item -> item.getItem().is(Items.DIAMOND)).isEmpty(), "алмазы выпали");
				test.succeed();
			}
		});
	}
}
