package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.inYard;
import static dev.dragonfly.gametest.Shipyard.launch;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.open;
import static dev.dragonfly.gametest.Shipyard.steer;

import dev.dragonfly.construct.ServerConstruct;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Корабль и берег рядом: огонь, лава и полив не знают, где кончается один и начинается другой. Случайные тики здесь в сто раз чаще. */
public class ShoreTest {
	private static final String GROW = "dragonfly-test:grow";

	private static void field(ServerLevel level, BlockPos pos, int moisture) {
		level.setBlockAndUpdate(pos, Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, moisture));
	}

	private static boolean soaked(ServerLevel level, BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		return state.is(Blocks.FARMLAND) && state.getValue(FarmBlock.MOISTURE) == FarmBlock.MAX_MOISTURE;
	}

	/** Плот в море, грядки по его бортам, и воды на плоту нет. Поит их само море, и пшеница растёт. А грядка этажом выше сохнет. */
	@GameTest(structure = WIDE, environment = GROW, maxTicks = 400, skyAccess = true)
	public void a_field_on_a_raft_drinks_the_sea(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 3, 0, 3, 20, 5, 20, Blocks.GLASS);
		fill(test, 4, 1, 4, 19, 3, 19, Blocks.WATER);
		fill(test, 4, 4, 4, 19, 7, 19, Blocks.AIR);
		fill(test, 7, 4, 7, 15, 4, 15, Blocks.OAK_PLANKS);
		fill(test, 11, 5, 11, 11, 5, 11, Blocks.OAK_PLANKS);
		ServerConstruct raft = launch(test, 7, 4, 7);
		BlockPos left = inYard(test, raft, 11, 4, 7), right = inYard(test, raft, 11, 4, 15), high = inYard(test, raft, 11, 5, 11);
		live(test, raft, t -> {
			if (t == 100) {
				// плот уже не качается: пока он нырял, посевы смыло бы
				for (BlockPos bed : List.of(left, right)) {
					// чуть влажные: сухая сама стала бы землёй, не дождавшись воды
					field(level, bed, 1);
					level.setBlockAndUpdate(bed.above(), Blocks.WHEAT.defaultBlockState());
				}
				field(level, high, FarmBlock.MAX_MOISTURE);
			}
			if (t > 100 && soaked(level, left) && soaked(level, right) && !level.getBlockState(high).is(Blocks.FARMLAND)
					&& level.getBlockState(left.above()).getValueOrElse(CropBlock.AGE, 0) > 1 && level.getBlockState(right.above()).getValueOrElse(CropBlock.AGE, 0) > 1) {
				check(test, raft.bounds().maxY > test.absolutePos(new BlockPos(0, 4, 0)).getY() + 0.5, "плот утонул: %s", raft.bounds());
				test.succeed();
			}
			check(test, t < 390, "у бортов %s и %s, на них %s и %s, наверху %s", level.getBlockState(left), level.getBlockState(right), level.getBlockState(left.above()),
					level.getBlockState(right.above()), level.getBlockState(high));
		});
	}

	/** Корабль с бассейном у причала поливает грядку на берегу, а уплыл — и она сохнет. */
	@GameTest(structure = WIDE, environment = GROW, maxTicks = 500)
	public void a_ship_waters_the_shore(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		fill(test, 2, 0, 2, 21, 0, 21, Blocks.STONE);
		fill(test, 8, 1, 8, 10, 2, 10, Blocks.STONE_BRICKS);
		test.setBlock(9, 2, 9, Blocks.WATER);
		BlockPos bed = test.absolutePos(new BlockPos(12, 1, 9));
		ServerConstruct ship = launch(test, 8, 1, 8);
		boolean[] watered = {false};
		live(test, ship, t -> {
			if (t == 3) {
				field(level, bed, 1);
			}
			if (!watered[0]) {
				steer(test, ship, Vec3.ZERO, Vec3.ZERO);
				watered[0] = t > 3 && soaked(level, bed);
				check(test, t < 200, "грядка у корабля: %s", level.getBlockState(bed));
			} else {
				steer(test, ship, new Vec3(ship.bounds().minX > test.absolutePos(BlockPos.ZERO).getX() + 2 ? -4 : 0, 0, 0), Vec3.ZERO);
				if (!soaked(level, bed)) {
					test.succeed();
				}
			}
		});
	}

	/** Сгорело ли здесь что-нибудь или горит сейчас. */
	private static boolean took(ServerLevel level, BlockPos low, BlockPos high) {
		int wool = 0;
		for (BlockPos pos : BlockPos.betweenClosed(low.offset(-2, -1, -2), high.offset(2, 5, 2))) {
			BlockState state = level.getBlockState(pos);
			if (state.is(Blocks.FIRE)) {
				return true;
			}
			wool += state.is(Blocks.WHITE_WOOL) ? 1 : 0;
		}
		return wool < 8;
	}

	/** Вечный огонь на незераке переходит на шерсть рядом: с берега на корабль, с корабля на берег и с одного корабля на другой. */
	@GameTest(structure = WIDE, environment = GROW, maxTicks = 900)
	public void fire_leaps_between_ships_and_the_shore(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		fill(test, 1, 0, 1, 22, 0, 22, Blocks.STONE);
		List<BooleanSupplier> caught = new ArrayList<>();
		ServerConstruct last = null;
		for (int i = 0; i < 9; i++) {
			int x = 2 + i % 3 * 7, z = 2 + i / 3 * 7;
			boolean hearth = i / 3 != 0, wool = i / 3 != 1;
			BlockPos fire = new BlockPos(x, 2, z), low = new BlockPos(x + 1, 1, z), high = new BlockPos(x + 2, 2, z + 1);
			if (hearth) {
				fill(test, x, 1, z, x, 1, z + 1, Blocks.STONE_BRICKS);
				last = launch(test, x, 1, z);
				level.setBlockAndUpdate(inYard(test, last, x, 1, z), Blocks.NETHERRACK.defaultBlockState());
				level.setBlockAndUpdate(inYard(test, last, x, 2, z), Blocks.FIRE.defaultBlockState());
			}
			fill(test, low.getX(), 1, z, high.getX(), 2, high.getZ(), Blocks.WHITE_WOOL);
			BlockPos from = test.absolutePos(low), to = test.absolutePos(high);
			if (wool) {
				last = launch(test, low.getX(), 1, z);
				from = inYard(test, last, low.getX(), 1, z);
				to = inYard(test, last, high.getX(), 2, high.getZ());
			}
			if (!hearth) {
				test.setBlock(x, 1, z, Blocks.NETHERRACK);
				test.setBlock(fire, Blocks.FIRE);
			}
			BlockPos a = from, b = to;
			caught.add(() -> took(level, a, b));
		}
		boolean[] done = new boolean[caught.size()];
		live(test, last, t -> {
			int left = 0;
			for (int i = 0; i < done.length; i++) {
				done[i] |= caught.get(i).getAsBoolean();
				left += done[i] ? 0 : 1;
			}
			check(test, t < 890, "занялись %s", Arrays.toString(done));
			if (left == 0) {
				test.succeed();
			}
		});
	}

	/** Огонь держится на деревянном борту, у которого горит, а отошёл корабль — гаснет. Внутри борта ему не вспыхнуть. */
	@GameTest(structure = WIDE, environment = GROW, maxTicks = 100)
	public void fire_holds_on_to_a_hull(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		fill(test, 2, 0, 2, 21, 0, 21, Blocks.STONE);
		fill(test, 8, 3, 8, 10, 4, 10, Blocks.OAK_LOG);
		ServerConstruct ship = launch(test, 8, 3, 8);
		BlockPos beside = test.absolutePos(new BlockPos(11, 4, 9)), away = beside.east(), over = beside.west().above();
		BlockState fire = Blocks.FIRE.defaultBlockState();
		live(test, ship, t -> {
			steer(test, ship, new Vec3(t > 5 ? -3 : 0, 0, 0), Vec3.ZERO);
			if (t == 5) {
				check(test, fire.canSurvive(level, beside) && fire.canSurvive(level, over) && !fire.canSurvive(level, away), "у борта %b, на палубе %b, в стороне %b",
						fire.canSurvive(level, beside), fire.canSurvive(level, over), fire.canSurvive(level, away));
				level.setBlock(beside, fire, Block.UPDATE_ALL);
			} else if (t > 5 && !level.getBlockState(beside).is(Blocks.FIRE)) {
				check(test, ship.bounds().maxX < beside.getX(), "огонь у борта погас сам");
				test.succeed();
			}
		});
	}
}
