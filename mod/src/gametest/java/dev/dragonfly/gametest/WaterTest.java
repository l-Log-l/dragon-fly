package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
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
import dev.dragonfly.construct.Depths;
import dev.dragonfly.construct.Rooms;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.construct.Sight;
import dev.dragonfly.entity.Figure;
import dev.dragonfly.entity.Ride;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Вода и лава внутри конструкций: в сухом трюме моря нет, а в залитом есть всё, что бывает в воде. Сервер, без окна. */
public class WaterTest {
	/** Трюм 5×5: пол на высоте 3, сверху открыт. От угла теста. */
	private static final int LOW = 9, HIGH = 13, FLOOR = 3;

	/** Корпус 7×5×7 с днищем из каменного кирпича: оно держит его в воде почти по борта. */
	private static ServerConstruct hull(GameTestHelper test, Block walls) {
		fill(test, LOW - 1, FLOOR, LOW - 1, HIGH + 1, FLOOR + 3, HIGH + 1, walls);
		fill(test, LOW - 1, FLOOR - 1, LOW - 1, HIGH + 1, FLOOR - 1, HIGH + 1, Blocks.STONE_BRICKS);
		fill(test, LOW, FLOOR, LOW, HIGH, FLOOR + 3, HIGH, Blocks.AIR);
		return launch(test, LOW - 1, FLOOR - 1, LOW - 1);
	}

	/** То же, но в море: оно стоит в стеклянном ящике 12×12, до высоты 6. */
	private static ServerConstruct afloat(GameTestHelper test) {
		sea(test);
		return hull(test, Blocks.OAK_PLANKS);
	}

	private static void sea(GameTestHelper test) {
		fill(test, 5, 0, 5, 18, 6, 18, Blocks.GLASS);
		// стеклянное дно трескается под каменным корпусом и потом его не держит
		fill(test, 5, 0, 5, 18, 0, 18, Blocks.STONE_BRICKS);
		fill(test, 6, 1, 6, 17, 5, 17, Blocks.WATER);
		fill(test, 6, 6, 6, 17, 6, 17, Blocks.AIR);
	}

	private static float pour(ServerConstruct ship, BlockPos yard, Fluid fluid, float blocks) {
		return ServerConstructs.of(ship.level()).pour(yard, fluid, blocks);
	}

	private static double water(ServerConstruct ship) {
		return ship.rooms().fills().stream().mapToDouble(Rooms.Fill::water).sum();
	}

	/** Поверхность единственной лужи, по высоте мира. */
	private static double surface(ServerConstruct ship) {
		return ship.surface(ship.rooms().fills().getFirst());
	}

	private static Mob pig(GameTestHelper test, double x, double y, double z) {
		return test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(x, y, z));
	}

	/** Клетка трюма ниже уровня моря, для мира там вода. А в трюме сухо: свинья стоит на полу и горит, и рыба там не заведётся. */
	@GameTest(structure = WIDE, maxTicks = 120)
	public void nobody_swims_in_a_dry_hold(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		ServerConstruct ship = afloat(test);
		Mob pig = pig(test, 11.5, FLOOR + 0.05, 11.5);
		live(test, ship, t -> {
			if (t == 10) {
				pig.igniteForSeconds(6);
			}
			if (t < 10) {
				return;
			}
			BlockPos feet = pig.blockPosition();
			check(test, level.getBlockState(feet).is(Blocks.WATER) && level.getBlockState(feet.above()).is(Blocks.WATER), "проверка пуста: у свиньи в мире %s", level.getBlockState(feet));
			check(test, !pig.isInWater() && !pig.isUnderWater() && !pig.isSwimming(), "свинья плавает в сухом трюме на тике %d", t);
			check(test, pig.onGround() && Ride.host(pig) == ship, "свинья не стоит на днище");
			check(test, pig.getAirSupply() == pig.getMaxAirSupply(), "свинья задыхается");
			check(test, pig.isOnFire(), "море потушило свинью в трюме");
			if (t == 60) {
				BlockPos outside = test.absolutePos(new BlockPos(6, 3, 6));
				check(test, SpawnPlacements.isSpawnPositionOk(EntityType.COD, level, outside), "треска не заводится и в море");
				check(test, !SpawnPlacements.isSpawnPositionOk(EntityType.COD, level, feet), "треска заводится в трюме");
				pig.discard();
				test.succeed();
			}
		});
	}

	/** Залитый трюм на ходу: свинья, вещь и лодка плавают в нём и едут вместе с ним, хотя для мира там воздух. */
	@GameTest(structure = WIDE, maxTicks = 200)
	public void a_flooded_hold_carries_its_swimmers(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		ServerConstruct ship = hull(test, Blocks.OAK_PLANKS);
		Mob[] pig = {null};
		Entity[] afloat = {null, null};
		int[] dry = {0};
		int[] sunk = {0};
		double[] sailed = {0};
		Vec3[] start = {null};
		live(test, ship, t -> {
			double phase = Math.max(t - 30, 0) * 0.05;
			steer(test, ship, new Vec3(3 * Math.sin(phase), 0.5 * Math.sin(phase * 2), 0), new Vec3(0, 0.4 * Math.sin(phase), 0.15 * Math.sin(phase * 1.5)));
			if (t == 3) {
				float poured = pour(ship, inYard(test, ship, 11, 4, 11), Fluids.WATER, 60);
				near(test, "налито", 60, poured, 0);
			} else if (t == 8) {
				near(test, "воды в трюме", 60, water(ship), 0.01);
				near(test, "поверхность", test.absolutePos(BlockPos.ZERO).getY() + FLOOR + 60 / 25.0, surface(ship), 0.02);
				pig[0] = test.spawn(EntityType.PIG, new Vec3(10.2, FLOOR + 1.4, 10.2)); // со своей волей: без неё свиньи не всплывают
				afloat[0] = test.spawn(EntityType.OAK_BOAT, new Vec3(12, FLOOR + 2.4, 12));
				Vec3 at = test.absoluteVec(new Vec3(12.5, FLOOR + 1.7, 9.5)); // со дна вещь всплывала бы минуту
				afloat[1] = new ItemEntity(level, at.x, at.y, at.z, new ItemStack(Items.STICK), 0, 0, 0);
				level.addFreshEntity(afloat[1]);
				start[0] = ship.frame().out(0, 0, 0);
			} else if (t >= 60) {
				double top = surface(ship);
				check(test, Ride.host(pig[0]) == ship, "свинья за бортом, тик %d", t);
				// у стенки игра подбрасывает пловца, чтобы он выбрался: два тика по 0,3, а дальше как бросок — почти на блок,
				// и после такого прыжка он ныряет с головой: всплывает он рывками, по случайному числу
				check(test, pig[0].getY() < top + 1.1 && pig[0].getY() > top - 1.7, "свинья на высоте %.2f, а вода %.2f", pig[0].getY(), top);
				sunk[0] = pig[0].isUnderWater() ? sunk[0] + 1 : 0;
				check(test, sunk[0] <= 25, "свинья ушла под воду, тик %d", t);
				dry[0] = pig[0].isInWater() || pig[0].getVehicle() == afloat[0] ? 0 : dry[0] + 1; // лодка подбирает пловцов
				check(test, dry[0] <= 14, "свинья не в воде дольше, чем длится такой прыжок, тик %d", t);
				near(test, "лодка на воде", top - afloat[0].getBbHeight() + 0.101, afloat[0].getY(), 0.2);
				check(test, afloat[1].isInWater() && afloat[1].getY() > top - 0.5, "вещь утонула: %.2f, вода %.2f", afloat[1].getY(), top);
				for (Entity entity : new Entity[] {pig[0], afloat[0], afloat[1]}) {
					check(test, ship.box().contains(ship.frame().in(entity.getX(), entity.getY(), entity.getZ())), "%s за бортом", entity);
				}
			}
			sailed[0] = Math.max(sailed[0], start[0] == null ? 0 : ship.frame().out(0, 0, 0).distanceTo(start[0]));
			if (t == 160) {
				check(test, sailed[0] > 2, "корабль стоял, и проверка пуста");
				near(test, "воды в трюме", 60, water(ship), 0.01);
				pig[0].discard();
				test.succeed();
			}
		});
	}

	private static void use(ServerPlayer player) {
		player.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 1, player.getYRot(), player.getXRot()));
	}

	/** Вёдра, раздатчик, губка и сухой бетон знают воду в трюме, хотя блоков у неё нет. */
	@GameTest(structure = WIDE, maxTicks = 200)
	public void a_hold_is_bailed_out(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		ServerConstruct ship = hull(test, Blocks.OAK_PLANKS);
		ServerPlayer[] player = {null};
		BlockPos[] cell = {null};
		live(test, ship, t -> {
			steer(test, ship, Vec3.ZERO, Vec3.ZERO);
			if (player[0] != null) {
				player[0].connection.tick();
				player[0].getCooldowns().tick();
			}
			switch (t) {
				case 3 -> {
					cell[0] = inYard(test, ship, 11, FLOOR, 11);
					pour(ship, cell[0], Fluids.WATER, 50);
					player[0] = guest(test, GameType.SURVIVAL);
				}
				case 10 -> {
					put(player[0], test.absoluteVec(new Vec3(11.5, FLOOR + 2, 9.5)));
					player[0].setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BUCKET));
					look(player[0], test.absoluteVec(new Vec3(11.5, FLOOR + 1.9, 11.5)));
					use(player[0]);
					check(test, player[0].getMainHandItem().is(Items.WATER_BUCKET), "ведро не зачерпнуло: %s", player[0].getMainHandItem());
					near(test, "воды сразу", 49, water(ship), 0.01);
				}
				case 15 -> {
					near(test, "воды после ведра", 49, water(ship), 0.01);
					put(player[0], test.absoluteVec(new Vec3(11.5, FLOOR + 2, 9.5)));
					look(player[0], test.absoluteVec(new Vec3(11.5, FLOOR + 0.5, 11.5)));
					use(player[0]);
					check(test, player[0].getMainHandItem().is(Items.BUCKET), "ведро не вылилось: %s", player[0].getMainHandItem());
				}
				case 20 -> {
					near(test, "воды после возврата", 50, water(ship), 0.01);
					put(player[0], test.absoluteVec(new Vec3(11.5, FLOOR + 2, 9.5)));
					player[0].setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.GLASS_BOTTLE));
					look(player[0], test.absoluteVec(new Vec3(11.5, FLOOR + 1.9, 11.5)));
					use(player[0]);
					check(test, player[0].getMainHandItem().is(Items.POTION), "бутылка пуста: %s", player[0].getMainHandItem());
					leave(player[0]);
					player[0] = null;

					BlockPos pump = inYard(test, ship, LOW - 1, FLOOR, 11);
					level.setBlockAndUpdate(pump, Blocks.DISPENSER.defaultBlockState().setValue(DispenserBlock.FACING, Direction.EAST));
					((DispenserBlockEntity) level.getBlockEntity(pump)).setItem(0, new ItemStack(Items.BUCKET));
					level.setBlockAndUpdate(pump.west(), Blocks.REDSTONE_BLOCK.defaultBlockState());
				}
				case 30 -> {
					BlockPos pump = inYard(test, ship, LOW - 1, FLOOR, 11);
					check(test, ((DispenserBlockEntity) level.getBlockEntity(pump)).getItem(0).is(Items.WATER_BUCKET), "раздатчик не качает: %s", ((DispenserBlockEntity) level.getBlockEntity(pump)).getItem(0));
					near(test, "воды после раздатчика", 49, water(ship), 0.01);
					Vec3 at = test.absoluteVec(new Vec3(10.5, FLOOR + 4, 10.5));
					FallingBlockEntity falling = FallingBlockEntity.fall(level, BlockPos.containing(at), Blocks.WHITE_CONCRETE_POWDER.defaultBlockState());
					falling.setDeltaMovement(0, -0.1, 0);
				}
				case 60 -> {
					int hard = 0;
					for (int y = FLOOR; y < FLOOR + 4; y++) {
						hard += level.getBlockState(inYard(test, ship, 10, y, 10)).is(Blocks.WHITE_CONCRETE) ? 1 : 0;
					}
					check(test, hard == 1, "сухой бетон не схватился в трюме");
					level.setBlockAndUpdate(cell[0], Blocks.SPONGE.defaultBlockState());
					check(test, level.getBlockState(cell[0]).is(Blocks.WET_SPONGE), "губка сухая");
				}
				case 65 -> {
					near(test, "воды после губки", 0, water(ship), 0.01);
					test.succeed();
				}
				default -> {
				}
			}
		});
	}

	/** Вода дошла до блоков трюма, и с ними то же, что с любыми другими под водой, хотя рядом с ними не сменилось ничего. */
	@GameTest(structure = WIDE, maxTicks = 220)
	public void rising_water_reaches_the_blocks(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		ServerConstruct ship = hull(test, Blocks.OAK_PLANKS);
		ServerPlayer[] player = {null};
		boolean[] signal = {false};
		live(test, ship, t -> {
			steer(test, ship, Vec3.ZERO, Vec3.ZERO);
			BlockPos torch = cell(ship, 1, 1, 1), dust = cell(ship, 2, 1, 1), fire = cell(ship, 3, 1, 1), powder = cell(ship, 5, 1, 1), lava = cell(ship, 1, 1, 5);
			BlockPos observer = cell(ship, 0, 2, 3), coral = cell(ship, 5, 1, 5), field = cell(ship, 3, 0, 5), planted = cell(ship, 3, 1, 3);
			if (player[0] != null) {
				player[0].connection.tick();
			}
			signal[0] |= t > 8 && level.getBlockState(observer).getValue(ObserverBlock.POWERED);
			switch (t) {
				case 3 -> {
					level.setBlockAndUpdate(torch, Blocks.TORCH.defaultBlockState());
					level.setBlockAndUpdate(dust, Blocks.REDSTONE_WIRE.defaultBlockState());
					level.setBlockAndUpdate(fire, Blocks.CAMPFIRE.defaultBlockState());
					level.setBlockAndUpdate(powder, Blocks.RED_CONCRETE_POWDER.defaultBlockState());
					level.setBlockAndUpdate(observer, Blocks.OBSERVER.defaultBlockState().setValue(ObserverBlock.FACING, Direction.EAST));
					// чуть влажная: сухая сама стала бы землёй, не дождавшись воды
					level.setBlockAndUpdate(field, Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, 1));
				}
				case 12 -> {
					check(test, !signal[0], "наблюдатель сработал до воды");
					level.setBlockAndUpdate(lava, Blocks.LAVA.defaultBlockState());
					pour(ship, inside(ship), Fluids.WATER, 60);
				}
				case 24 -> {
					check(test, level.getBlockState(torch).isAir() && level.getBlockState(dust).isAir(), "под водой %s и %s", level.getBlockState(torch), level.getBlockState(dust));
					BlockState out = level.getBlockState(fire);
					check(test, out.is(Blocks.CAMPFIRE) && !out.getValue(CampfireBlock.LIT) && !out.getValue(CampfireBlock.WATERLOGGED), "под водой %s", out);
					check(test, level.getBlockState(powder).is(Blocks.RED_CONCRETE), "под водой %s", level.getBlockState(powder));
					check(test, level.getBlockState(lava).is(Blocks.OBSIDIAN), "лава под водой: %s", level.getBlockState(lava));
					check(test, signal[0], "наблюдатель не заметил воду");
					level.getBlockState(field).randomTick(level, field, level.getRandom());
					check(test, level.getBlockState(field).getValue(FarmBlock.MOISTURE) == FarmBlock.MAX_MOISTURE, "грядка под водой сухая");
					level.setBlockAndUpdate(coral, Blocks.BRAIN_CORAL_BLOCK.defaultBlockState());
					check(test, level.getFluidState(torch).is(Fluids.WATER) && level.getFluidState(torch).isSource(), "в клетке двора %s", level.getFluidState(torch));

					player[0] = guest(test, GameType.SURVIVAL);
					put(player[0], test.absoluteVec(new Vec3(11.5, FLOOR + 1.5, 9.5)));
					place(player[0], new ItemStack(Items.OAK_FENCE), test.absoluteVec(new Vec3(11.5, FLOOR, 11.5)));
					BlockState fence = level.getBlockState(planted);
					check(test, fence.is(Blocks.OAK_FENCE) && !fence.getValue(FenceBlock.WATERLOGGED), "под водой поставлено %s", fence);
					level.destroyBlock(planted, false);
					check(test, level.getBlockState(planted).isAir(), "на месте забора %s", level.getBlockState(planted));
					place(player[0], new ItemStack(Items.KELP), test.absoluteVec(new Vec3(11.5, FLOOR, 11.5)));
					check(test, level.getBlockState(planted).isAir(), "ламинария посажена, и воды стало больше");
				}
				case 150 -> {
					check(test, level.getBlockState(coral).is(Blocks.BRAIN_CORAL_BLOCK), "коралл в залитом трюме погиб");
					check(test, ship.rooms().fills().size() == 1 && liquids(ship) == 0, "в трюме появились блоки воды");
					leave(player[0]);
					test.succeed();
				}
				default -> {
				}
			}
		});
	}

	/** Сколько в корабле блоков воды и лавы. */
	private static long liquids(ServerConstruct ship) {
		AABB box = ship.box().move(ship.zero);
		return BlockPos.betweenClosedStream(box).filter(pos -> box.contains(Vec3.atCenterOf(pos)) && ship.level().getBlockState(pos).liquid()).count();
	}

	private static void place(ServerPlayer player, ItemStack item, Vec3 at) {
		player.setItemInHand(InteractionHand.MAIN_HAND, item);
		player.connection.handleUseItemOn(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, Sight.inYard(player.level(), look(player, at)), 1));
	}

	/** Палуба ушла под воду, и море смыло факел и погасило костёр, хотя сами они с места не сдвинулись. */
	@GameTest(structure = WIDE, maxTicks = 120)
	public void the_sea_washes_a_sunken_deck(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 5, 0, 5, 18, 6, 18, Blocks.GLASS);
		fill(test, 6, 1, 6, 17, 4, 17, Blocks.WATER);
		fill(test, 6, 5, 6, 17, 6, 17, Blocks.AIR);
		fill(test, 10, 5, 10, 13, 5, 13, Blocks.OAK_PLANKS);
		test.setBlock(10, 6, 10, Blocks.TORCH);
		test.setBlock(13, 6, 13, Blocks.CAMPFIRE);
		ServerConstruct raft = launch(test, 10, 5, 10);
		BlockPos torch = inYard(test, raft, 10, 6, 10), fire = inYard(test, raft, 13, 6, 13);
		live(test, raft, t -> {
			steer(test, raft, new Vec3(0, t < 15 ? 0 : t < 45 ? -2 : 2, 0), Vec3.ZERO);
			if (t == 14) {
				check(test, level.getBlockState(torch).is(Blocks.TORCH) && level.getBlockState(fire).getValue(CampfireBlock.LIT), "над водой %s и %s", level.getBlockState(torch), level.getBlockState(fire));
			} else if (t == 45) {
				check(test, level.getBlockState(torch).isAir() && !level.getBlockState(fire).getValue(CampfireBlock.LIT), "под водой %s и %s", level.getBlockState(torch), level.getBlockState(fire));
				check(test, level.getFluidState(torch).is(FluidTags.WATER), "под водой в клетке палубы нет воды");
			} else if (t == 90) {
				check(test, level.getFluidState(torch).isEmpty() && !level.getBlockState(fire).getValue(CampfireBlock.WATERLOGGED), "над водой мокро: %s", level.getBlockState(fire));
				test.succeed();
			}
		});
	}

	/** Вода из источника на палубе стекает по борту и кончается у киля, а сесть кораблю не мешает. */
	@GameTest(structure = WIDE, maxTicks = 260)
	public void deck_water_runs_down_to_the_keel(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		fill(test, 9, 4, 9, 14, 5, 14, Blocks.OAK_PLANKS);
		ServerConstruct ship = launch(test, 9, 4, 9);
		live(test, ship, t -> {
			if (t < 120) {
				steer(test, ship, Vec3.ZERO, Vec3.ZERO);
			}
			if (t == 3) {
				level.setBlockAndUpdate(cell(ship, 0, 2, 0), Blocks.WATER.defaultBlockState());
			} else if (t == 119) {
				// теперь в коробке корабля и эта вода, и нижний угол у неё другой
				check(test, liquids(ship) == 7 && level.getBlockState(cell(ship, 1, 0, 0)).is(Blocks.WATER) && level.getBlockState(cell(ship, 0, 0, 1)).is(Blocks.WATER), "воды в клетках: %d", liquids(ship));
				check(test, ship.box().minY == ship.solid().minY, "вода свисает ниже киля");
				check(test, ship.solid().getYsize() == 3 && ship.solid().getXsize() == 6 && ship.box().getXsize() <= 8, "коробка корабля %s", ship.box());
				check(test, ship.cells().size() == 73, "блоков в корабле %d", ship.cells().size());
				try {
					ServerConstructs.of(level).land(ship, null);
				} catch (AssemblyException refused) {
					throw test.assertionException(refused.reason());
				}
			} else if (t > 119 && ServerConstructs.of(level).get(ship.id) == null) {
				test.succeed();
			}
		});
	}

	/** Водопад с острова на землю при спуске не уезжает с ним: ниже киля не свисает ни блока, а на палубе вода течёт дальше. */
	@GameTest(structure = WIDE, maxTicks = 120)
	public void a_waterfall_is_left_behind(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		fill(test, 9, 8, 9, 14, 9, 14, Blocks.OAK_PLANKS);
		test.setBlock(9, 10, 9, Blocks.WATER);
		LongOpenHashSet all = new LongOpenHashSet();
		ServerConstruct[] ship = {null};
		test.onEachTick(() -> {
			long t = test.getTick();
			if (t == 60) {
				int hangs = 0;
				for (BlockPos pos : BlockPos.betweenClosed(test.absolutePos(new BlockPos(7, 2, 7)), test.absolutePos(new BlockPos(16, 10, 16)))) {
					BlockState state = level.getBlockState(pos);
					if (state.is(Blocks.WATER) || state.is(Blocks.OAK_PLANKS)) {
						all.add(pos.asLong());
						hangs += state.is(Blocks.WATER) && pos.getY() < test.absolutePos(new BlockPos(0, 8, 0)).getY() ? 1 : 0;
					}
				}
				check(test, hangs > 5, "проверка пуста: ниже острова воды %d", hangs);
				try {
					ship[0] = Assembly.assemble(level, all);
				} catch (AssemblyException refused) {
					throw test.assertionException(refused.reason());
				}
			} else if (t > 60 && t < 100) {
				steer(test, ship[0], Vec3.ZERO, Vec3.ZERO);
			} else if (t == 100) {
				check(test, ship[0].box().minY == ship[0].solid().minY, "ниже киля свисает на %.0f", ship[0].solid().minY - ship[0].box().minY);
				check(test, liquids(ship[0]) > 3, "на палубе сухо: %d", liquids(ship[0]));
				test.succeed();
			}
		});
	}

	/** Лава, натёкшая в деревянный трюм, поджигает его, а пожар на корабле идёт, как в мире: игра ищет рядом игроков, и они рядом. */
	@GameTest(structure = WIDE, maxTicks = 60)
	public void lava_sets_a_wooden_hold_on_fire(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		ServerConstruct ship = hull(test, Blocks.OAK_PLANKS);
		ServerPlayer player = guest(test, GameType.CREATIVE);
		put(player, test.absoluteVec(new Vec3(11.5, FLOOR + 4, LOW - 0.5)));
		live(test, ship, t -> {
			steer(test, ship, Vec3.ZERO, Vec3.ZERO);
			player.connection.tick();
			if (t == 3) {
				pour(ship, inside(ship), Fluids.LAVA, 25);
			} else if (t == 10) {
				BlockPos edge = cell(ship, 1, 1, 3);
				FluidState lava = level.getFluidState(edge);
				check(test, lava.is(FluidTags.LAVA), "лавы у борта нет");
				boolean burns = false;
				for (int i = 0; i < 400 && !burns; i++) {
					lava.randomTick(level, edge, level.getRandom());
					burns = BlockPos.betweenClosedStream(cell(ship, 0, 0, 0), cell(ship, 6, 6, 6)).anyMatch(pos -> level.getBlockState(pos).is(Blocks.FIRE));
				}
				leave(player);
				check(test, burns, "лава не подожгла доски");
				test.succeed();
			}
		});
	}

	/** Плот из брёвен в озере лавы загорается сам, без пробоин и трюма: как такие же брёвна, поставленные в лаву. */
	@GameTest(structure = WIDE, maxTicks = 1500)
	public void a_raft_in_a_lava_lake_catches_fire(GameTestHelper test) {
		burn(test, false);
	}

	/** Перевернулся вверх дном — горит точно так же. */
	@GameTest(structure = WIDE, maxTicks = 1500)
	public void an_upturned_raft_catches_fire_too(GameTestHelper test) {
		burn(test, true);
	}

	private static void burn(GameTestHelper test, boolean upturned) {
		open(test);
		ServerLevel level = test.getLevel();
		fill(test, 2, 0, 2, 21, 2, 21, Blocks.STONE);
		fill(test, 3, 1, 3, 20, 2, 20, Blocks.LAVA);
		ServerPlayer player = guest(test, GameType.CREATIVE);
		put(player, test.absoluteVec(new Vec3(1.5, 4, 1.5)));
		List<ServerConstruct> rafts = new ArrayList<>();
		for (int x = 4; x < 20; x += 4) {
			for (int z = 4; z < 20; z += 5) {
				// перевёрнутый остаётся вверх дном, только если он плоский: брус с квадратным боком в лаве ложится на ребро
				fill(test, x, 4, z, x + 2, upturned ? 4 : 5, z + 2, Blocks.OAK_LOG);
				rafts.add(launch(test, x, 4, z));
			}
		}
		long[] burnt = new long[rafts.size()];
		Map<BlockPos, Integer> under = new HashMap<>();
		live(test, rafts.getFirst(), t -> {
			player.connection.tick();
			if (upturned && t <= 21) {
				rafts.forEach(raft -> steer(test, raft, Vec3.ZERO, new Vec3(t <= 20 ? Math.PI : 0, 0, 0)));
				return;
			}
			for (int i = 0; i < burnt.length; i++) {
				ServerConstruct raft = rafts.get(i);
				if (upturned && burnt[i] == 0) {
					check(test, Figure.up(raft) == Direction.DOWN, "плот %d не перевернулся: вверх смотрит %s, тик %d", i, Figure.up(raft), t);
				}
				for (BlockPos pos : Shipyard.cells(raft)) {
					if (burnt[i] == 0 && level.getBlockState(pos).is(Blocks.FIRE)) {
						burnt[i] = t;
					}
				}
			}
			for (ServerConstruct raft : rafts) {
				// плот качнуло, и лава накрыла огонь: через миг он гаснет
				for (BlockPos pos : Shipyard.cells(raft)) {
					Vec3 at = raft.toWorld(Vec3.atCenterOf(pos));
					under.merge(pos.immutable(), level.getBlockState(pos).is(Blocks.FIRE) && fluid(level, at.x, at.y, at.z) ? 1 : -99, (was, one) -> one < 0 ? 0 : was + 1);
				}
				check(test, Collections.max(under.values()) < 6, "огонь горит под лавой, тик %d", t);
			}
			// поджигает случай: на одну попытку уходит в среднем от шести секунд до двадцати, у плоского дольше
			check(test, t < 1490, "загорелись %s", Arrays.toString(burnt));
			if (Arrays.stream(burnt).filter(at -> at > 0).count() >= 12) {
				leave(player);
				test.succeed();
			}
		});
	}

	/** Лава в трюме жжёт, и трюм на ходу её не расплёскивает. */
	@GameTest(structure = WIDE, maxTicks = 100)
	public void lava_in_the_hold_burns(GameTestHelper test) {
		open(test);
		ServerConstruct ship = hull(test, Blocks.COBBLESTONE);
		Mob[] pig = {null};
		live(test, ship, t -> {
			steer(test, ship, new Vec3(t < 30 ? 0 : 1, 0, 0), Vec3.ZERO);
			if (t == 3) {
				pour(ship, inYard(test, ship, 11, FLOOR, 11), Fluids.LAVA, 40);
				check(test, pour(ship, inYard(test, ship, 11, FLOOR, 11), Fluids.WATER, 10) == 0, "вода налилась в лаву");
			} else if (t == 8) {
				pig[0] = pig(test, 11.5, FLOOR + 1, 11.5);
			} else if (t == 25) {
				check(test, pig[0].isInLava() && pig[0].isOnFire() && pig[0].getHealth() < pig[0].getMaxHealth(), "лава не жжёт: в ней %b, здоровья %.1f", pig[0].isInLava(), pig[0].getHealth());
				pig[0].discard();
				test.succeed();
			}
		});
	}

	/** Борт пробит ниже уровня моря. Вода прибывает постепенно, и над ней ещё сухо. */
	@GameTest(structure = WIDE, maxTicks = 200)
	public void a_breach_floods_the_hold(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		ServerConstruct ship = afloat(test);
		Mob pig = pig(test, 12.5, FLOOR + 0.05, 12.5);
		int[] wet = {0};
		live(test, ship, t -> {
			if (t == 20) {
				check(test, !pig.isInWater(), "вода ещё до пробоины");
				level.removeBlock(inYard(test, ship, LOW - 1, FLOOR, 11), false);
			}
			Vec3 middle = ship.frame().out(ship.box().getCenter().x, ship.box().minY + 1, ship.box().getCenter().z);
			double top = t > 22 && ship.rooms().wet() ? surface(ship) : 0;
			check(test, t > 25 || top == 0 || top - middle.y < 1, "в первые тики натекло на %.2f блока", top - middle.y);
			if (top != 0 && top > middle.y + 0.1 && wet[0]++ == 0) {
				check(test, fluid(level, middle.x, top - 0.02, middle.z), "под поверхностью нет воды");
				check(test, !fluid(level, middle.x, top + 0.3, middle.z), "над поверхностью уже вода");
			}
			if (wet[0] > 0 && pig.isInWater() && pig.getFluidHeight(FluidTags.WATER) > 0.3) {
				pig.discard();
				test.succeed();
			}
		});
	}

	/**
	 * Губка в трюме с пробоиной. Сухая ждёт, пока вода до неё дойдёт; вобранное море наливает снова, пока дыру не заделали, а после
	 * этого трюм остаётся сухим.
	 */
	@GameTest(structure = WIDE, maxTicks = 250)
	public void a_sponge_fights_a_leak(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		sea(test);
		// каменный корпус ложится на дно: борта всё ещё выше моря, и уровень в нём ничто не качает
		ServerConstruct ship = hull(test, Blocks.STONE_BRICKS);
		double surface = test.absoluteVec(new Vec3(0, 6 - 1 / 9.0, 0)).y;
		double[] full = {0};
		BlockPos[] holes = new BlockPos[3];
		BlockPos[] shelf = {null};
		live(test, ship, t -> {
			switch (t) {
				case 20 -> {
					shelf[0] = inYard(test, ship, HIGH, FLOOR + 1, HIGH);
					level.setBlockAndUpdate(shelf[0], Blocks.SPONGE.defaultBlockState());
					pour(ship, inside(ship), Fluids.WATER, 20);
				}
				case 32 -> {
					check(test, level.getBlockState(shelf[0]).is(Blocks.SPONGE), "губка намокла раньше, чем вода до неё дошла");
					pour(ship, inside(ship), Fluids.WATER, 20);
				}
				case 42 -> {
					check(test, level.getBlockState(shelf[0]).is(Blocks.WET_SPONGE), "вода накрыла губку, а та сухая");
					near(test, "воды после губки на полке", 0, water(ship), 0.01);
					pour(ship, inside(ship), Fluids.WATER, 90);
					for (int i = 0; i < holes.length; i++) {
						holes[i] = inYard(test, ship, LOW - 1, FLOOR, 10 + i);
						level.removeBlock(holes[i], false);
					}
				}
				case 110 -> {
					near(test, "вода вровень с морем", surface, surface(ship), 0.02);
					full[0] = water(ship);
					check(test, full[0] > 90, "воды всего %.1f", full[0]);
					check(test, ship.rooms().leaky(ship.room(inside(ship))), "трюм цел, и проверка пуста");
					level.setBlockAndUpdate(inside(ship), Blocks.SPONGE.defaultBlockState());
					check(test, level.getBlockState(inside(ship)).is(Blocks.WET_SPONGE), "губка в дырявом трюме сухая");
				}
				case 112 -> check(test, water(ship) < full[0] - 55, "губка вобрала мало: осталось %.1f из %.1f", water(ship), full[0]);
				case 170 -> {
					check(test, water(ship) > full[0] / 2 && water(ship) < full[0] - 5, "море наливает не так: %.1f из %.1f", water(ship), full[0]);
					for (BlockPos hole : holes) {
						level.setBlockAndUpdate(hole, Blocks.STONE_BRICKS.defaultBlockState());
					}
				}
				case 173, 176 -> {
					BlockPos next = t == 173 ? inside(ship).east() : inside(ship).below();
					level.setBlockAndUpdate(next, Blocks.SPONGE.defaultBlockState());
					check(test, level.getBlockState(next).is(Blocks.WET_SPONGE), "губка сухая, а воды %.1f", water(ship));
				}
				case 200 -> {
					check(test, !ship.rooms().leaky(ship.room(inside(ship).west())), "заделанный трюм всё ещё течёт");
					near(test, "воды в заделанном трюме", 0, water(ship), 0.01);
					test.succeed();
				}
				default -> {
				}
			}
		});
	}

	/**
	 * Губка на плоту коснулась моря и вобрала его, как вобрала бы, поставь её туда рукой: разом до 64 блоков. Плот повёрнут на восьмую
	 * оборота и накренён: касается она воды углом, а не гранью.
	 */
	@GameTest(structure = WIDE, maxTicks = 120)
	public void a_sponge_drinks_the_sea(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 3, 0, 3, 20, 7, 20, Blocks.GLASS);
		fill(test, 4, 1, 4, 19, 3, 19, Blocks.WATER);
		fill(test, 4, 4, 4, 19, 7, 19, Blocks.AIR);
		fill(test, 11, 6, 11, 13, 6, 13, Blocks.OAK_PLANKS);
		test.setBlock(12, 5, 12, Blocks.SPONGE);
		ServerConstruct raft = launch(test, 12, 6, 12);
		BlockPos sponge = inYard(test, raft, 12, 5, 12);
		int full = sources(test);
		live(test, raft, t -> {
			boolean wet = level.getBlockState(sponge).is(Blocks.WET_SPONGE);
			// 16 тиков поворота, а потом вниз
			steer(test, raft, new Vec3(0, t <= 16 || wet ? 0 : -1, 0), t <= 16 ? new Vec3(0.6, 0.98, 0) : Vec3.ZERO);
			if (t == 16) {
				check(test, full == 16 * 16 * 3 && sources(test) == full && level.getBlockState(sponge).is(Blocks.SPONGE), "намокла над водой: источников %d", sources(test));
			} else if (wet) {
				int left = sources(test);
				check(test, full - left >= 60 && full - left <= 65, "вобрала %d блоков", full - left);
				test.succeed();
			}
		});
	}

	/** Сколько в бассейне проверки источников. */
	private static int sources(GameTestHelper test) {
		int count = 0;
		for (BlockPos pos : BlockPos.betweenClosed(4, 1, 4, 19, 3, 19)) {
			count += test.getLevel().getFluidState(test.absolutePos(pos)).isSource() ? 1 : 0;
		}
		return count;
	}

	/** Губка упала с палубы в залитый трюм того же корабля: сама она теперь конструкция, а вода — чужая, и блоков у неё нет. */
	@GameTest(structure = WIDE, maxTicks = 160)
	public void a_sponge_drinks_a_flooded_hold(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		sea(test);
		ServerConstruct ship = hull(test, Blocks.STONE_BRICKS);
		test.setBlock(12, 7, 12, Blocks.SPONGE);
		ServerConstruct[] sponge = {null};
		live(test, ship, t -> {
			if (t == 20) {
				pour(ship, inside(ship), Fluids.WATER, 90);
				sponge[0] = launch(test, 12, 7, 12);
			} else if (t > 20) {
				if (level.getBlockState(BlockPos.of(sponge[0].cells().iterator().nextLong())).is(Blocks.WET_SPONGE)) {
					check(test, sponge[0].bounds().minY < surface(ship) + 1, "намокла в воздухе");
					near(test, "воды в трюме", 90 - 64, water(ship), 1);
					test.succeed();
				}
			}
		});
	}

	private static boolean fluid(Level level, double x, double y, double z) {
		BlockPos cell = BlockPos.containing(x, y, z);
		return !Depths.at(level, cell, x, y, z, level.getFluidState(cell)).isEmpty();
	}

	/** Бассейн накренён и вертится. Вода в нём из блоков и кренится вместе с палубой: где стоит она, там плывут, а рядом с ней сухо. */
	@GameTest(structure = WIDE, maxTicks = 200)
	public void a_pool_tilts_with_its_deck(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		fill(test, 8, FLOOR, 8, 14, FLOOR + 2, 14, Blocks.OAK_PLANKS);
		fill(test, 9, FLOOR + 1, 9, 13, FLOOR + 2, 13, Blocks.AIR);
		ServerConstruct ship = launch(test, 8, FLOOR, 8);
		BlockPos low = inYard(test, ship, 9, FLOOR + 1, 9), high = inYard(test, ship, 13, FLOOR + 2, 13);
		Mob pig = pig(test, 11.5, FLOOR + 1.05, 11.5);
		RandomSource random = RandomSource.create(5);
		int[] hits = {0, 0};
		live(test, ship, t -> {
			steer(test, ship, new Vec3(0, t < 40 ? 1 : 0, 0), t < 5 ? Vec3.ZERO : new Vec3(0.3, 0.6, 0.1));
			if (t == 2) {
				BlockPos.betweenClosed(low, high).forEach(pos -> level.setBlockAndUpdate(pos, Blocks.WATER.defaultBlockState()));
			}
			if (t < 5) {
				return;
			}
			AABB bounds = ship.bounds();
			for (int i = 0; i < 40; i++) {
				double x = bounds.minX + random.nextDouble() * bounds.getXsize(), y = bounds.minY + random.nextDouble() * bounds.getYsize(), z = bounds.minZ + random.nextDouble() * bounds.getZsize();
				Vec3 at = ship.toYard(x, y, z);
				BlockPos yard = BlockPos.containing(at);
				boolean pool = level.getBlockState(yard).is(Blocks.WATER);
				boolean wet = pool && (level.getBlockState(yard.above()).is(Blocks.WATER) || at.y - yard.getY() < 8 / 9.0);
				check(test, fluid(level, x, y, z) == wet, "тик %d: в клетке %s на высоте %.3f вода %s", t, yard.subtract(low), at.y - yard.getY(), !wet);
				check(test, level.getFluidState(yard).isEmpty() != pool, "тик %d: в клетке двора %s вода %s", t, yard.subtract(low), !pool);
				hits[wet ? 0 : 1]++;
			}
			check(test, pig.isInWater() && Ride.host(pig) == ship, "тик %d: свинья в бассейне: в воде %s, едет %s", t, pig.isInWater(), Ride.host(pig) == ship);
			if (t == 80) {
				check(test, ship.frame().turnIn(new Vec3(0, 1, 0)).y < 0.8, "проверка пуста: крена нет");
				check(test, hits[0] > 200 && hits[1] > 1000, "проверка пуста: в воде %d, в воздухе %d", hits[0], hits[1]);
				pig.discard();
				test.succeed();
			}
		});
	}

	/** Под водой взрыв блоков не ломает. В сухом трюме ломает, хотя для мира там море, а в залитом — нет, хотя для мира там воздух. */
	@GameTest(structure = WIDE, maxTicks = 100)
	public void water_smothers_an_explosion(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		ServerConstruct ship = afloat(test);
		live(test, ship, t -> {
			steer(test, ship, Vec3.ZERO, Vec3.ZERO);
			Vec3 at = ship.toWorld(Vec3.atCenterOf(inside(ship)));
			int blocks = t >= 10 && t <= 21 ? ship.cells().size() : 0;
			if (t == 10) {
				pour(ship, inside(ship), Fluids.WATER, 100);
			} else if (t == 15) {
				level.explode(null, at.x, at.y, at.z, 3, Level.ExplosionInteraction.TNT);
				check(test, ship.cells().size() == blocks, "взрыв в залитом трюме сломал блоков: %d", blocks - ship.cells().size());
				pour(ship, inside(ship), Fluids.WATER, -100);
			} else if (t == 20) {
				check(test, !ship.rooms().wet() && level.getFluidState(BlockPos.containing(at)).is(FluidTags.WATER), "проверка пуста");
				level.explode(null, at.x, at.y, at.z, 3, Level.ExplosionInteraction.TNT);
				check(test, ship.cells().size() < blocks - 5, "взрыв в сухом трюме сломал блоков: %d", blocks - ship.cells().size());
				test.succeed();
			}
		});
	}

	/** Клетка двора, считая от угла корабля. */
	private static BlockPos cell(ServerConstruct ship, int x, int y, int z) {
		return BlockPos.containing(ship.box().getMinPosition()).offset(ship.zero).offset(x, y, z);
	}

	/** Середина трюма. */
	private static BlockPos inside(ServerConstruct ship) {
		return cell(ship, 3, 2, 3);
	}

	/** Натёкшее в трюм после посадки — обычные блоки воды, со дна и ровно столько же. */
	@GameTest(structure = WIDE, maxTicks = 200)
	public void a_flooded_hold_lands_as_blocks(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		ServerConstruct ship = hull(test, Blocks.OAK_PLANKS);
		live(test, ship, t -> {
			if (t < 30) {
				steer(test, ship, Vec3.ZERO, new Vec3(0, 0.3, 0));
			}
			if (t == 5) {
				pour(ship, inside(ship), Fluids.WATER, 60);
			} else if (t == 30) {
				try {
					ServerConstructs.of(level).land(ship, null);
				} catch (AssemblyException refused) {
					throw test.assertionException(refused.reason());
				}
			} else if (t > 30 && ServerConstructs.of(level).get(ship.id) == null) {
				int[] layers = new int[8];
				for (BlockPos pos : BlockPos.betweenClosed(0, 0, 0, 23, 7, 23)) {
					if (test.getBlockState(pos).is(Blocks.WATER)) {
						check(test, test.getBlockState(pos).getFluidState().isSource(), "вода растеклась: %s", pos.toShortString());
						layers[pos.getY()]++;
					}
				}
				int low = IntStream.range(0, 8).filter(y -> layers[y] > 0).findFirst().orElse(0);
				check(test, layers[low] == 25 && layers[low + 1] == 25 && layers[low + 2] == 10, "вода легла слоями %s", Arrays.toString(layers));
				test.succeed();
			}
		});
	}

	private static @Nullable ServerConstruct find(ServerLevel level, UUID uuid) {
		return ServerConstructs.of(level).all().stream().filter(ship -> ship.uuid.equals(uuid) && ship.embodied()).findFirst().orElse(null);
	}

	/** Корабль возвращается с диска таким же: налитое на месте, а пробитый, но ещё сухой трюм не полон воды. */
	@GameTest(structure = WIDE, maxTicks = 200)
	public void water_survives_a_rest(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		ServerConstruct ship = afloat(test);
		double[] was = {0};
		int[] back = {0};
		live(test, ship, t -> {
			if (t <= 33) {
				steer(test, ship, Vec3.ZERO, Vec3.ZERO); // с водой в трюме он ушёл бы ко дну
			}
			if (t == 10) {
				pour(ship, inside(ship), Fluids.WATER, 30);
			} else if (t == 30) {
				near(test, "воды", 30, water(ship), 0.01);
				// пробоина у самой палубы: море туда почти не достаёт, и трюм держится одной памятью
				level.removeBlock(cell(ship, 0, 2, 3), false);
			} else if (t == 33) {
				check(test, ship.rooms().leaky(ship.room(inside(ship))), "трюм цел, и проверка пуста");
				was[0] = water(ship);
				ServerConstructs.of(level).rest(ship);
				check(test, find(level, ship.uuid) == null, "корабль не лёг на диск");
			} else if (t > 40 && back[0] == 0) {
				back[0] = ServerConstructs.of(level).summon(ship.uuid, true) == null ? 0 : t;
			}
			ServerConstruct returned = back[0] == 0 ? null : find(level, ship.uuid);
			if (returned != null && returned.rooms().wet()) {
				check(test, returned != ship, "вернулся не с диска");
				near(test, "воды после возвращения", was[0], water(returned), 3);
				check(test, returned.rooms().leaky(returned.room(inside(returned))), "пробоина забыта");
				test.succeed();
			}
			check(test, back[0] == 0 || t < back[0] + 20, "вода не вернулась");
		});
	}
}
