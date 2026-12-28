package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.adopt;
import static dev.dragonfly.gametest.Shipyard.assemble;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.find;
import static dev.dragonfly.gametest.Shipyard.floor;
import static dev.dragonfly.gametest.Shipyard.guest;
import static dev.dragonfly.gametest.Shipyard.inYard;
import static dev.dragonfly.gametest.Shipyard.launch;
import static dev.dragonfly.gametest.Shipyard.leave;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.look;
import static dev.dragonfly.gametest.Shipyard.near;
import static dev.dragonfly.gametest.Shipyard.open;
import static dev.dragonfly.gametest.Shipyard.put;
import static dev.dragonfly.gametest.Shipyard.steer;

import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.construct.Assembly;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.construct.Sight;
import dev.dragonfly.content.Contents;
import dev.dragonfly.content.Corners;
import dev.dragonfly.content.LaunchBlock;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Спуск и посадка: что едет, что остаётся и как всё это возвращается на место. Сервер, без окна. */
public class DockTest {
	private static void land(GameTestHelper test, ServerConstruct ship) {
		try {
			ServerConstructs.of(test.getLevel()).land(ship, null);
		} catch (AssemblyException refused) {
			throw test.assertionException(refused.reason());
		}
	}

	private static boolean landed(GameTestHelper test, ServerConstruct ship) {
		return ServerConstructs.of(test.getLevel()).get(ship.id) == null;
	}

	/** Едет всё, что связано гранью или ребром, и то, что на нём держится. Земля, трава на ней и задетое только углом остаются. */
	@GameTest(maxTicks = 40)
	public void what_is_connected_goes_and_the_ground_stays(GameTestHelper test) {
		floor(test);
		fill(test, 2, 1, 2, 4, 1, 4, Blocks.OAK_PLANKS);
		test.setBlock(5, 2, 4, Blocks.SPRUCE_PLANKS);
		test.setBlock(6, 3, 5, Blocks.BIRCH_PLANKS);
		test.setBlock(3, 2, 3, Blocks.TORCH);
		test.setBlock(1, 0, 2, Blocks.GRASS_BLOCK);
		test.setBlock(1, 1, 2, Blocks.SHORT_GRASS);
		ServerConstruct ship = launch(test, 3, 1, 3);
		check(test, ship.cells().size() == 11, "поехало блоков: %d", ship.cells().size());
		test.assertBlockPresent(Blocks.BIRCH_PLANKS, 6, 3, 5);
		test.assertBlockPresent(Blocks.SHORT_GRASS, 1, 1, 2);
		test.assertBlockPresent(Blocks.STONE, 3, 0, 3);
		check(test, test.getLevel().getBlockState(inYard(test, ship, 3, 2, 3)).is(Blocks.TORCH), "факел не поехал");
		test.succeed();
	}

	/**
	 * Дом без пола стоит прямо на земле. Дверь, фонарь у стены, знамя и сугроб держатся за землю и остаются на ней, а что держится за
	 * дом — едет. Киянкой при этом ударили по самой двери.
	 */
	@GameTest(maxTicks = 40)
	public void what_stands_on_the_ground_stays_there(GameTestHelper test) {
		floor(test);
		fill(test, 1, 1, 1, 5, 3, 5, Blocks.OAK_PLANKS);
		fill(test, 2, 1, 2, 4, 2, 4, Blocks.AIR);
		BlockState door = Blocks.OAK_DOOR.defaultBlockState();
		test.setBlock(3, 1, 5, door.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
		test.setBlock(3, 2, 5, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
		test.setBlock(6, 1, 3, Blocks.LANTERN);
		test.setBlock(6, 1, 1, Blocks.WHITE_BANNER);
		test.setBlock(3, 4, 3, Blocks.LANTERN);
		test.setBlock(4, 4, 3, Blocks.RED_CARPET);
		BlockState drift = Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 4);
		test.setBlock(6, 1, 5, drift);
		test.setBlock(2, 4, 2, drift);
		test.setBlock(6, 3, 5, Blocks.OAK_PLANKS);
		test.setBlock(6, 2, 5, Blocks.POINTED_DRIPSTONE.defaultBlockState().setValue(PointedDripstoneBlock.TIP_DIRECTION, Direction.DOWN));
		test.setBlock(1, 2, 6, Blocks.WALL_TORCH.defaultBlockState().setValue(WallTorchBlock.FACING, Direction.SOUTH));
		test.setBlock(2, 1, 2, Blocks.CHEST);
		((BaseContainerBlockEntity) test.getBlockEntity(new BlockPos(2, 1, 2), BaseContainerBlockEntity.class)).setItem(0, new ItemStack(Items.DIAMOND, 7));
		ServerConstruct ship = launch(test, 3, 2, 5);
		ServerLevel level = test.getLevel();
		check(test, left(test).size() == 5, "на земле осталось: %s", left(test));
		test.assertBlockPresent(Blocks.SNOW, 6, 1, 5);
		test.assertBlockProperty(new BlockPos(3, 1, 5), DoorBlock.HALF, DoubleBlockHalf.LOWER);
		test.assertBlockProperty(new BlockPos(3, 2, 5), DoorBlock.HALF, DoubleBlockHalf.UPPER);
		test.assertBlockPresent(Blocks.LANTERN, 6, 1, 3);
		test.assertBlockPresent(Blocks.WHITE_BANNER, 6, 1, 1);
		check(test, level.getBlockState(inYard(test, ship, 3, 4, 3)).is(Blocks.LANTERN) && level.getBlockState(inYard(test, ship, 4, 4, 3)).is(Blocks.RED_CARPET)
				&& level.getBlockState(inYard(test, ship, 1, 2, 6)).is(Blocks.WALL_TORCH) && level.getBlockState(inYard(test, ship, 6, 2, 5)).is(Blocks.POINTED_DRIPSTONE)
				&& level.getBlockState(inYard(test, ship, 2, 4, 2)) == drift, "что держалось за дом, не поехало");
		check(test, level.getBlockEntity(inYard(test, ship, 2, 1, 2)) instanceof BaseContainerBlockEntity chest && chest.getItem(0).getCount() == 7, "сундук приехал не таким");
		live(test, ship, t -> {
			if (t == 5) {
				test.assertBlockPresent(Blocks.OAK_DOOR, 3, 2, 5);
				check(test, level.getEntitiesOfClass(ItemEntity.class, test.getBounds()).isEmpty() && level.getEntitiesOfClass(ItemEntity.class, ship.box().inflate(2).move(ship.zero)).isEmpty(), "что-то сломалось и выпало");
				test.succeed();
			}
		});
	}

	private static List<BlockPos> left(GameTestHelper test) {
		return find(test, state -> !state.isAir() && !state.is(Blocks.STONE) && !state.is(Blocks.BARRIER));
	}

	/** Бамбук растёт из земли, кувшинки лежат на воде. Задевают они и корабль, и сарай за ними, но друг с другом их не связывают. */
	@GameTest
	public void a_grove_binds_nothing(GameTestHelper test) {
		floor(test);
		fill(test, 1, 1, 1, 2, 3, 6, Blocks.OAK_PLANKS);
		fill(test, 5, 1, 1, 6, 3, 6, Blocks.SPRUCE_PLANKS);
		fill(test, 3, 0, 2, 4, 0, 2, Blocks.DIRT);
		fill(test, 3, 1, 2, 4, 3, 2, Blocks.BAMBOO);
		fill(test, 3, 0, 5, 4, 0, 5, Blocks.WATER);
		fill(test, 3, 1, 5, 4, 1, 5, Blocks.LILY_PAD);
		ServerConstruct ship = launch(test, 1, 1, 1);
		check(test, ship.cells().size() == 36, "поехало блоков: %d", ship.cells().size());
		check(test, find(test, Blocks.SPRUCE_PLANKS).size() == 36 && find(test, Blocks.BAMBOO).size() == 6 && find(test, Blocks.LILY_PAD).size() == 2, "осталось: %s", left(test));
		test.succeed();
	}

	/** Коробкой берут всё, что в неё попало, но трава и цветы растут на лугу и на нём остаются. Так же и на палубе, когда отделяют её кусок. */
	@GameTest(maxTicks = 40)
	public void a_box_leaves_the_meadow(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 0, 0, 0, 7, 0, 7, Blocks.GRASS_BLOCK);
		fill(test, 2, 1, 2, 4, 1, 4, Blocks.OAK_PLANKS);
		test.setBlock(5, 1, 5, Blocks.SHORT_GRASS);
		test.setBlock(6, 1, 5, Blocks.POPPY);
		DoublePlantBlock.placeAt(level, Blocks.SUNFLOWER.defaultBlockState(), test.absolutePos(new BlockPos(1, 1, 5)), Block.UPDATE_ALL);
		test.setBlock(3, 2, 3, Blocks.LANTERN);
		test.setBlock(2, 2, 2, Blocks.RED_CARPET);
		ServerConstruct ship = assemble(test, 0, 1, 0, 7, 4, 7);
		check(test, ship.cells().size() == 11, "поехало блоков: %d", ship.cells().size());
		check(test, find(test, Blocks.SUNFLOWER).size() == 2 && find(test, Blocks.POPPY).size() == 1 && find(test, Blocks.SHORT_GRASS).size() == 1, "на лугу: %s", left(test));
		LongOpenHashSet corner = new LongOpenHashSet();
		for (BlockPos pos : List.of(new BlockPos(2, 1, 2), new BlockPos(2, 2, 2), new BlockPos(3, 2, 3))) {
			corner.add(inYard(test, ship, pos.getX(), pos.getY(), pos.getZ()).asLong());
		}
		live(test, ship, t -> {
			if (t == 5) {
				ServerConstruct off;
				try {
					off = adopt(test, ServerConstructs.of(level).split(ship, corner, null));
				} catch (AssemblyException refused) {
					throw test.assertionException(refused.reason());
				}
				check(test, off.cells().size() == 2, "отделилось блоков: %d", off.cells().size());
				check(test, ship.cells().size() == 9 && level.getBlockState(inYard(test, ship, 3, 2, 3)).is(Blocks.LANTERN), "фонарь ушёл с палубы: %s", ship.cells().size());
				test.succeed();
			}
		});
	}

	/** На одной земле и стоящем на ней фонаре корабля не соберёшь, и фонарь при этом цел. */
	@GameTest(maxTicks = 20)
	public void nothing_but_a_lantern_is_not_a_ship(GameTestHelper test) {
		floor(test);
		test.setBlock(3, 1, 3, Blocks.LANTERN);
		try {
			ServerConstruct ship = Assembly.launch(test.getLevel(), test.absolutePos(new BlockPos(3, 1, 3)), null);
			adopt(test, ship);
			throw test.assertionException(Component.literal("фонарь стал кораблём"));
		} catch (AssemblyException refused) {
			test.assertBlockPresent(Blocks.LANTERN, 3, 1, 3);
			test.succeed();
		}
	}

	/** Корабль лёг на землю вверх дном. Посадка поднимает его, переворачивает и ставит на киль там же, ничего не сломав ни в нём, ни под ним. */
	@GameTest(structure = WIDE, maxTicks = 400)
	public void an_overturned_ship_lands_on_its_keel(GameTestHelper test) {
		open(test);
		fill(test, 2, 0, 2, 21, 0, 21, Blocks.DIRT);
		fill(test, 6, 6, 9, 16, 6, 13, Blocks.OAK_PLANKS);
		fill(test, 13, 7, 10, 15, 8, 12, Blocks.OAK_PLANKS);
		test.setBlock(11, 7, 11, Blocks.CHEST);
		test.getBlockEntity(new BlockPos(11, 7, 11), BaseContainerBlockEntity.class).setItem(3, new ItemStack(Items.COAL, 5));
		ServerConstruct ship = assemble(test, 6, 6, 9, 16, 8, 13);
		int planks = 11 * 5 + 3 * 2 * 3;
		double floor = test.absolutePos(new BlockPos(0, 1, 0)).getY();
		int[] lies = {0}, asked = {0}, ground = {0};
		live(test, ship, t -> {
			if (t <= 20) {
				steer(test, ship, Vec3.ZERO, new Vec3(Math.PI, 0, 0));
			} else if (lies[0] == 0) {
				boolean near = ship.bounds().minY < floor + 0.3;
				steer(test, ship, near ? Vec3.ZERO : new Vec3(0, -3, 0), Vec3.ZERO);
				lies[0] = near ? t : 0;
			} else if (asked[0] == 0 && t > lies[0] + 20) {
				check(test, ship.frame().upright() < -0.8, "не перевернулся: %.2f", ship.frame().upright());
				land(test, ship);
				asked[0] = t;
				ground[0] = find(test, Blocks.DIRT).size();
			} else if (asked[0] != 0 && landed(test, ship)) {
				System.out.printf("ПОСАДКА: вверх дном, 11×5: %d тиков%n", t - asked[0]);
				check(test, find(test, Blocks.OAK_PLANKS).size() == planks, "досок %d из %d", find(test, Blocks.OAK_PLANKS).size(), planks);
				check(test, find(test, Blocks.DIRT).size() == ground[0], "земли %d из %d", find(test, Blocks.DIRT).size(), ground[0]);
				BlockPos chest = find(test, Blocks.CHEST).getFirst();
				check(test, test.getBlockState(chest.below()).is(Blocks.OAK_PLANKS) && test.getBlockState(chest.above()).isAir(), "сундук стоит не на палубе");
				check(test, test.getBlockEntity(chest, BaseContainerBlockEntity.class).getItem(3).getCount() == 5, "сундук пуст");
				test.succeed();
			}
		});
	}

	/** Повернувшись почти на четверть, корабль доворачивает и встаёт со всем, что на нём есть: вещами, ступенями, рамками, свиньёй. */
	@GameTest(structure = WIDE, maxTicks = 200)
	public void a_ship_turns_and_lands_with_all_it_has(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		fill(test, 9, 3, 9, 14, 3, 12, Blocks.OAK_PLANKS);
		test.setBlock(10, 4, 10, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.NORTH));
		test.getBlockEntity(new BlockPos(10, 4, 10), BaseContainerBlockEntity.class).setItem(3, new ItemStack(Items.COAL, 5));
		test.setBlock(12, 4, 9, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST));
		test.setBlock(13, 4, 11, Blocks.STONE);
		ItemFrame wall = new ItemFrame(level, test.absolutePos(new BlockPos(13, 4, 12)), Direction.SOUTH);
		ItemFrame ground = new ItemFrame(level, test.absolutePos(new BlockPos(9, 4, 12)), Direction.UP);
		wall.setItem(new ItemStack(Items.CLOCK));
		ground.setItem(new ItemStack(Items.ARROW));
		ground.setRotation(1);
		level.addFreshEntity(wall);
		level.addFreshEntity(ground);
		ServerConstruct ship = assemble(test, 9, 3, 9, 14, 4, 12);
		Pig pig = test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(11.5, 4, 11.5));
		int[] down = {0};
		live(test, ship, t -> {
			if (t < 25) {
				steer(test, ship, Vec3.ZERO, new Vec3(0, 1.2, 0));
			} else if (t == 25) {
				land(test, ship);
			} else if (landed(test, ship) && down[0]++ == 0) {
				check(test, t < 60, "садился %d тиков", t - 25);
				check(test, find(test, Blocks.OAK_PLANKS).size() == 24, "досок %d", find(test, Blocks.OAK_PLANKS).size());
				BlockPos chest = find(test, Blocks.CHEST).getFirst(), stairs = find(test, Blocks.OAK_STAIRS).getFirst();
				check(test, test.getBlockState(chest).getValue(ChestBlock.FACING) == Direction.WEST, "сундук смотрит на %s", test.getBlockState(chest).getValue(ChestBlock.FACING));
				check(test, test.getBlockState(stairs).getValue(StairBlock.FACING) == Direction.NORTH, "ступени смотрят на %s", test.getBlockState(stairs).getValue(StairBlock.FACING));
				check(test, test.getBlockEntity(chest, BaseContainerBlockEntity.class).getItem(3).getCount() == 5, "уголь пропал");
				List<ItemFrame> frames = level.getEntitiesOfClass(ItemFrame.class, test.getBounds());
				check(test, frames.size() == 2, "рамок %d", frames.size());
				for (ItemFrame frame : frames) {
					check(test, frame.survives(), "рамка %s ни на чём не держится", frame.getDirection());
					check(test, frame.getDirection() == (frame.getItem().is(Items.CLOCK) ? Direction.EAST : Direction.UP), "рамка смотрит на %s", frame.getDirection());
					check(test, !frame.getItem().is(Items.ARROW) || frame.getRotation() == 7, "стрелка повёрнута на %d", frame.getRotation());
				}
			} else if (down[0] > 0 && down[0]++ == 10) {
				check(test, pig.isAlive() && pig.onGround(), "свинья не на палубе");
				near(test, "высота свиньи", find(test, Blocks.OAK_PLANKS).getFirst().getY() + 1, pig.getY() - test.absolutePos(BlockPos.ZERO).getY(), 0.01);
				test.succeed();
			}
		});
	}

	/** Палубу опустили на ковёр. Встать в его клетку нельзя, и она поднимается на блок выше. */
	@GameTest(maxTicks = 200)
	public void a_taken_place_makes_it_land_higher(GameTestHelper test) {
		floor(test);
		fill(test, 2, 1, 2, 5, 1, 5, Blocks.WHITE_CARPET);
		fill(test, 2, 3, 2, 5, 3, 5, Blocks.OAK_PLANKS);
		ServerConstruct deck = assemble(test, 2, 3, 2, 5, 3, 5);
		live(test, deck, t -> {
			if (t < 50) {
				steer(test, deck, new Vec3(0, -1, 0), Vec3.ZERO);
			} else if (t == 60) {
				near(test, "палуба на ковре", 1 + 1 / 16.0, deck.bounds().minY - test.absolutePos(BlockPos.ZERO).getY(), 0.01);
				land(test, deck);
			} else if (t > 60 && landed(test, deck)) {
				check(test, find(test, Blocks.WHITE_CARPET).size() == 16, "ковёр помят");
				check(test, find(test, Blocks.OAK_PLANKS).stream().allMatch(pos -> pos.getY() == 2), "палуба встала не туда");
				test.succeed();
			}
		});
	}

	/** Корпус построен прямо в воде. После спуска внутри сухо, море на прежнем месте целое, а после посадки сухо и в мире. */
	@GameTest(structure = WIDE, maxTicks = 300)
	public void a_hull_built_in_water_is_dry_inside(GameTestHelper test) {
		fill(test, 5, 0, 5, 18, 4, 18, Blocks.GLASS);
		fill(test, 6, 1, 6, 17, 4, 17, Blocks.WATER);
		fill(test, 9, 3, 9, 13, 5, 13, Blocks.OAK_PLANKS);
		fill(test, 10, 4, 10, 12, 4, 12, Blocks.WATER);
		fill(test, 10, 5, 10, 12, 5, 12, Blocks.AIR);
		test.setBlock(11, 3, 8, Blocks.OAK_SLAB.defaultBlockState().setValue(SlabBlock.WATERLOGGED, true));
		ServerConstruct ship = launch(test, 9, 3, 9);
		ServerLevel level = test.getLevel();
		BlockPos hold = inYard(test, ship, 11, 4, 11);
		check(test, level.getBlockState(hold).isAir(), "в трюме вода");
		check(test, !level.getBlockState(inYard(test, ship, 11, 3, 8)).getValue(BlockStateProperties.WATERLOGGED), "полублок увёз море");
		for (BlockPos pos : BlockPos.betweenClosed(6, 1, 6, 17, 4, 17)) {
			check(test, test.getBlockState(pos).is(Blocks.WATER) && test.getBlockState(pos).getFluidState().isSource(), "дыра в море: %s", pos.toShortString());
		}
		live(test, ship, t -> {
			if (t == 80) {
				near(test, "высота днища на плаву", 3.4, ship.bounds().minY - test.absolutePos(BlockPos.ZERO).getY(), 0.6);
				check(test, level.getBlockState(hold).getFluidState().isEmpty(), "внутрь натекло");
				land(test, ship);
			} else if (t > 80 && landed(test, ship)) {
				List<BlockPos> planks = find(test, Blocks.OAK_PLANKS);
				int low = planks.stream().mapToInt(BlockPos::getY).min().orElseThrow();
				BlockPos bottom = planks.stream().filter(pos -> pos.getY() == low).skip(12).findFirst().orElseThrow();
				check(test, test.getBlockState(bottom.above()).isAir(), "над днищем %s", test.getBlockState(bottom.above()));
				check(test, test.getBlockState(bottom.below()).is(Blocks.WATER), "под днищем %s", test.getBlockState(bottom.below()));
				BlockPos slab = find(test, Blocks.OAK_SLAB).getFirst();
				check(test, test.getBlockState(slab).getValue(BlockStateProperties.WATERLOGGED) == slab.getY() <= 4, "полублок у воды сухой");
				test.succeed();
			}
		});
	}

	/** Воду, налитую в бассейн на палубе, корабль увозит с собой, она весит, и с ним же возвращается. */
	@GameTest(structure = WIDE, maxTicks = 200)
	public void a_pool_on_the_deck_goes_along(GameTestHelper test) {
		open(test);
		fill(test, 9, 3, 9, 13, 4, 13, Blocks.OAK_PLANKS);
		fill(test, 10, 4, 10, 12, 4, 12, Blocks.WATER);
		ServerConstruct ship = launch(test, 9, 3, 9);
		ServerLevel level = test.getLevel();
		BlockPos pool = inYard(test, ship, 11, 4, 11);
		check(test, find(test, Blocks.WATER).isEmpty(), "вода осталась висеть в мире");
		live(test, ship, t -> {
			if (t < 30) {
				steer(test, ship, new Vec3(1, 0, 0), Vec3.ZERO);
			} else if (t == 30) {
				check(test, level.getBlockState(pool).is(Blocks.WATER), "бассейн пуст: %s", level.getBlockState(pool));
				// девять кубометров воды и сорок одна доска
				check(test, ship.mass() > 9000 + 41 * 300 && ship.mass() < 9000 + 41 * 900, "масса %.0f кг", ship.mass());
				land(test, ship);
			} else if (landed(test, ship)) {
				check(test, find(test, Blocks.WATER).size() == 9, "воды в мире %d", find(test, Blocks.WATER).size());
				check(test, find(test, Blocks.WATER).stream().allMatch(pos -> test.getBlockState(pos).getFluidState().isSource()), "вода растеклась");
				test.succeed();
			}
		});
	}

	/** Рычаг у киля спускает постройку, а красный блок, поставленный к килю уже на палубе, сажает её. */
	@GameTest(maxTicks = 200)
	public void a_keel_obeys_redstone(GameTestHelper test) {
		floor(test);
		fill(test, 3, 1, 3, 5, 1, 5, Blocks.OAK_PLANKS);
		test.setBlock(3, 1, 3, Contents.KEEL);
		test.setBlock(2, 1, 3, Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.FLOOR));
		ServerLevel level = test.getLevel();
		BlockPos keel = test.absolutePos(new BlockPos(3, 1, 3));
		test.pullLever(2, 1, 3);
		ServerConstruct[] ship = {null};
		int[] tick = {0};
		test.onEachTick(() -> {
			int t = ++tick[0];
			if (t == 3) {
				ship[0] = ServerConstructs.of(level).near(new AABB(keel)).stream().findFirst().orElse(null);
				check(test, ship[0] != null && level.getBlockState(keel).isAir(), "киль не сработал");
				Shipyard.adopt(test, ship[0]);
				BlockState now = level.getBlockState(inYard(test, ship[0], 3, 1, 3));
				check(test, now.is(Contents.KEEL) && now.getValue(LaunchBlock.AFLOAT), "киль не знает, что он на плаву: %s", now);
				test.assertBlockPresent(Blocks.LEVER, 2, 1, 3);
			} else if (t == 8) {
				BlockPos inside = inYard(test, ship[0], 3, 1, 3);
				check(test, !level.getBlockState(inside).getValue(LaunchBlock.POWERED), "рычаг остался в мире, а киль под током");
				level.setBlockAndUpdate(inside.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
			} else if (t > 8 && landed(test, ship[0])) {
				check(test, level.getBlockState(keel).is(Contents.KEEL) && !level.getBlockState(keel).getValue(LaunchBlock.AFLOAT), "киль не на месте: %s", level.getBlockState(keel));
				test.succeed();
			}
		});
	}

	private static void strike(ServerPlayer player, Vec3 at) {
		player.connection.handleUseItemOn(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, Sight.inYard(player.level(), look(player, at)), 1));
	}

	/** Киянка в руках игрока: спустить, отметить коробку и отделить кусок, посадить. */
	@GameTest(structure = WIDE, maxTicks = 200)
	public void a_mallet_launches_splits_and_lands(GameTestHelper test) {
		fill(test, 6, 0, 6, 17, 0, 17, Blocks.STONE);
		fill(test, 10, 1, 10, 15, 1, 10, Blocks.OAK_PLANKS);
		test.setBlock(12, 1, 10, Blocks.SPRUCE_PLANKS);
		ServerLevel level = test.getLevel();
		ServerPlayer player = guest(test, GameType.SURVIVAL);
		player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Contents.MALLET));
		BlockPos corner = test.absolutePos(BlockPos.ZERO);
		put(player, test.absoluteVec(new Vec3(12.5, 1, 12.5)));
		ServerConstruct[] ship = {null, null};
		int[] tick = {0};
		test.onEachTick(() -> {
			int t = ++tick[0];
			player.getCooldowns().tick(); // сам гость не тикает
			Vec3 face = test.absoluteVec(new Vec3(11.5, 1.5, 11));
			if (t == 5) {
				strike(player, face);
				ship[0] = ServerConstructs.of(level).near(new AABB(corner.offset(12, 1, 10))).stream().findFirst().orElse(null);
				check(test, ship[0] != null && ship[0].cells().size() == 6, "киянка не спустила постройку");
				Shipyard.adopt(test, ship[0]);
			} else if (t == 25) {
				player.setShiftKeyDown(true);
				strike(player, face);
				strike(player, test.absoluteVec(new Vec3(10.5, 1.5, 11)));
				Corners corners = Corners.of(player.getMainHandItem(), level);
				check(test, corners != null && corners.second().isPresent(), "углы не отмечены: %s", corners);
				player.setShiftKeyDown(false);
				strike(player, face);
				check(test, ship[0].cells().size() == 4, "в прежней осталось %d", ship[0].cells().size());
				check(test, Corners.of(player.getMainHandItem(), level) == null, "углы не забыты");
				ship[1] = ServerConstructs.of(level).all().stream().filter(one -> one != ship[0] && one.bounds().intersects(test.getBounds())).findFirst().orElse(null);
				check(test, ship[1] != null && ship[1].cells().size() == 2, "кусок не отделился");
			} else if (t == 45) {
				strike(player, test.absoluteVec(new Vec3(13.5, 1.5, 11)));
				check(test, ServerConstructs.of(level).landing(ship[0]), "киянка не сажает");
			} else if (t > 45 && landed(test, ship[0])) {
				test.assertBlockPresent(Blocks.OAK_PLANKS, 13, 1, 10);
				test.assertBlockPresent(Blocks.SPRUCE_PLANKS, 12, 1, 10);
				check(test, !landed(test, ship[1]), "сел и отделённый кусок");
				leave(player);
				test.succeed();
			}
		});
	}
}
