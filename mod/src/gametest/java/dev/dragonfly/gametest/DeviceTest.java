package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.assemble;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.inYard;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.near;
import static dev.dragonfly.gametest.Shipyard.open;
import static dev.dragonfly.gametest.Shipyard.play;

import dev.dragonfly.Tuning;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.device.Ballast;
import dev.dragonfly.api.device.Device;
import dev.dragonfly.api.device.Devices;
import dev.dragonfly.api.device.Gyro;
import dev.dragonfly.api.device.Helm;
import dev.dragonfly.api.device.Surface;
import dev.dragonfly.api.device.Thrust;
import dev.dragonfly.api.device.Wing;
import dev.dragonfly.api.physics.Fields;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.device.DeviceBook;
import dev.dragonfly.settings.Clerk;
import dev.dragonfly.terrain.Dimensions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BlastFurnaceBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DropperBlock;
import net.minecraft.world.level.block.EndRodBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

/**
 * Устройства блоков глазами мода: сказал один раз, что блок делает, а дальше корабль летит сам и ничего не забывает.
 *
 * <p>Проверку зовут между концом тика мира и шагом движка: толчок отсюда попадёт в этот же шаг, а устройство основа спросит уже в следующем тике.
 */
public class DeviceTest {
	private static final double FALL = 9.81, TICK = 0.05, FORCE = 20_000;
	/** Что велено блокам, которые ни о чём не судят по своему виду. */
	private static final Map<BlockPos, Device> SAID = new HashMap<>();

	static {
		Devices.define(Blocks.END_ROD, (level, pos, state) -> Thrust.along(state.getValue(EndRodBlock.FACING)).newtons(FORCE));
		Devices.define(Blocks.DROPPER, (level, pos, state) -> level.getBlockEntity(pos) instanceof Container box
				? Thrust.along(state.getValue(DropperBlock.FACING)).newtons(1000).power(box.countItem(Items.COAL) / 64.0) : null);
		Devices.define(Blocks.LOOM, (level, pos, state) -> SAID.get(pos));
	}

	private static void say(GameTestHelper test, BlockPos yard, Device device) {
		SAID.put(yard, device);
		Devices.changed(test.getLevel(), yard);
	}

	private static double force(GameTestHelper test, BlockPos yard) {
		return Devices.force(test.getLevel(), yard);
	}

	/** Невесомый корабль: что его ни сдвинь, а виноваты будут одни устройства. */
	private static ServerConstruct afloat(GameTestHelper test, int x1, int y1, int z1, int x2, int y2, int z2) {
		ServerConstruct ship = assemble(test, x1, y1, z1, x2, y2, z2);
		ship.body().setGravity(0);
		return ship;
	}

	private static void same(GameTestHelper test, String what, Vec3 expected, Vec3 actual, double error) {
		check(test, expected.distanceTo(actual) <= error, "%s: ждали %s, вышло %s", what, expected, actual);
	}

	private static ServerConstruct split(GameTestHelper test, ServerConstruct ship, List<BlockPos> blocks) {
		try {
			return ship.split(blocks);
		} catch (AssemblyException refused) {
			throw test.assertionException(refused.reason());
		}
	}

	/** Блок тянет туда, куда смотрит: повернули — тянет в другую сторону, сломали — не тянет. */
	@GameTest(maxTicks = 120, skyAccess = true)
	public void a_block_pulls_the_way_it_looks(GameTestHelper test) {
		open(test);
		fill(test, 2, 4, 3, 4, 4, 3, Blocks.STONE_BRICKS);
		test.setBlock(3, 4, 3, Blocks.END_ROD.defaultBlockState().setValue(EndRodBlock.FACING, Direction.EAST));
		BlockPos ashore = test.absolutePos(new BlockPos(3, 4, 3));
		check(test, force(test, ashore) == 0, "в мире, а тянет");
		ServerConstruct ship = afloat(test, 2, 4, 3, 4, 4, 3);
		BlockPos rod = inYard(test, ship, 3, 4, 3);
		Vec3[] was = {null};
		live(test, ship, t -> {
			// разогнавшись, корабль чувствует и воздух: на это — допуск
			double gain = 10 * TICK * FORCE / ship.mass(), air = 0.005;
			if (t % 20 == 5) {
				was[0] = ship.velocity();
			} else if (t == 15) {
				same(test, "на восток", new Vec3(gain, 0, 0), ship.velocity().subtract(was[0]), air);
				near(test, "сила", FORCE, force(test, rod), 1);
				test.getLevel().setBlockAndUpdate(rod, test.getLevel().getBlockState(rod).setValue(EndRodBlock.FACING, Direction.UP));
			} else if (t == 35) {
				same(test, "вверх", new Vec3(0, gain, 0), ship.velocity().subtract(was[0]), air);
				near(test, "сила", FORCE, force(test, rod), 1);
				test.getLevel().removeBlock(rod, false);
			} else if (t == 55) {
				same(test, "без него", Vec3.ZERO, ship.velocity().subtract(was[0]), air);
				check(test, force(test, rod) == 0, "сломан, а тянет %s", force(test, rod));
				test.succeed();
			}
		});
	}

	/** Сила из блок-сущности: положили угля — потянул сильнее, и говорить об этом никому не надо. Точно так же, как такая же сила от самого мода. */
	@GameTest(maxTicks = 80, skyAccess = true)
	public void what_a_block_keeps_decides(GameTestHelper test) {
		BlockState box = Blocks.DROPPER.defaultBlockState().setValue(DropperBlock.FACING, Direction.UP);
		test.setBlock(1, 2, 1, box);
		test.setBlock(5, 2, 5, box);
		ServerConstruct own = afloat(test, 1, 2, 1, 1, 2, 1), pushed = afloat(test, 5, 2, 5, 5, 2, 5);
		BlockPos place = inYard(test, own, 1, 2, 1);
		live(test, own, t -> {
			if (t == 2) {
				check(test, force(test, place) == 0, "пустой, а тянет");
				((Container) test.getLevel().getBlockEntity(place)).setItem(0, new ItemStack(Items.COAL, 32));
			} else if (t > 2 && t <= 32) {
				pushed.body().applyForce(new Vec3(0, 500, 0));
			}
			if (t == 33) {
				near(test, "скорость", pushed.velocity().y, own.velocity().y, 1e-4);
				near(test, "ускорение", 30 * TICK * 500 / own.mass(), own.velocity().y, 1e-3);
				near(test, "сила", 500, force(test, place), 0.1);
				((Container) test.getLevel().getBlockEntity(place)).removeItem(0, 32);
			} else if (t == 40) {
				check(test, force(test, place) == 0, "уголь вынули, а тянет");
				test.succeed();
			}
		});
	}

	/** Чего основа сама не заметит, о том ей скажет мод. А сказал то же самое — корабль и не проснётся. */
	@GameTest(maxTicks = 120, skyAccess = true)
	public void a_mod_says_when_something_changes(GameTestHelper test) {
		test.setBlock(3, 4, 3, Blocks.LOOM);
		ServerConstruct ship = assemble(test, 3, 4, 3, 3, 4, 3);
		BlockPos loom = inYard(test, ship, 3, 4, 3);
		double[] high = {0};
		// шар несёт ровно себя
		SAID.put(loom, Thrust.up().kilograms(ship.body().mass()));
		live(test, ship, t -> {
			Devices.changed(test.getLevel(), loom);
			if (t == 1) {
				high[0] = ship.frame().y;
			} else if (t == 60) {
				near(test, "висит", high[0], ship.frame().y, 0.05);
				near(test, "держит свой вес", ship.mass() * FALL, force(test, loom), ship.mass() * FALL / 16);
				check(test, ship.asleep(), "висит и не спит");
				SAID.put(loom, null);
			} else if (t == 70) {
				check(test, ship.velocity().y < -3 && force(test, loom) == 0, "шара нет, а падает со скоростью %s", ship.velocity().y);
				test.succeed();
			}
		});
	}

	/** Парашют: спускается с такой скоростью, при которой воздух держит его вес. Сила у крыла — вдоль того, поперёк чего оно стоит. */
	@GameTest(maxTicks = 80, skyAccess = true)
	public void a_wing_is_held_by_the_air(GameTestHelper test) {
		test.setBlock(3, 6, 3, Blocks.LOOM);
		ServerConstruct ship = assemble(test, 3, 6, 3, 3, 6, 3);
		double area = 500;
		BlockPos loom = inYard(test, ship, 3, 6, 3);
		say(test, loom, Wing.across(Direction.UP).area(area));
		live(test, ship, t -> {
			if (t == 30) {
				// плоская пластина поперёк потока: сопротивление 1,2
				double speed = Math.sqrt(2 * ship.mass() * FALL / (1.225 * 1.2 * area));
				near(test, "скорость", -speed, ship.velocity().y, speed * 0.05);
				near(test, "сила", ship.mass() * FALL, force(test, loom), Math.max(ship.mass() * FALL, 10 * area) / 16);
				test.succeed();
			}
		});
	}

	/** Разломился корабль, сошёл на диск или сменился движок — двигатели остаются при своих блоках. */
	@GameTest(maxTicks = 160, skyAccess = true, environment = "dragonfly-test:again")
	public void engines_stay_with_their_blocks(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		open(test);
		fill(test, 1, 2, 3, 6, 2, 3, Blocks.STONE_BRICKS);
		BlockState rod = Blocks.END_ROD.defaultBlockState();
		test.setBlock(2, 2, 3, rod.setValue(EndRodBlock.FACING, Direction.NORTH));
		test.setBlock(5, 2, 3, rod.setValue(EndRodBlock.FACING, Direction.SOUTH));
		ServerConstruct[] ships = {assemble(test, 1, 2, 3, 6, 2, 3), null};
		BlockPos[] rods = {inYard(test, ships[0], 2, 2, 3), null};
		List<BlockPos> half = new ArrayList<>();
		for (int x = 4; x <= 6; x++) {
			half.add(inYard(test, ships[0], x, 2, 3));
		}
		Vec3[] was = new Vec3[2];
		live(test, ships[0], t -> {
			if (t == 2) {
				ships[1] = Shipyard.adopt(test, split(test, ships[0], half));
				ships[1].forEachBlock((pos, state) -> rods[1] = state.is(Blocks.END_ROD) ? pos : rods[1]);
			}
			for (int i = 0; t > 2 && i < 2; i++) {
				String after = "половина " + i + ", " + (t < 40 ? "раскол" : t < 80 ? "смена движка" : "диск");
				Vec3 gain = Direction.NORTH.getUnitVec3().scale((i == 0 ? 1 : -1) * 10 * TICK * FORCE / ships[i].body().mass());
				switch (t % 20) {
					case 3 -> {
						// качели: иначе за две секунды улетела бы туда, где мир уже спит
						ships[i].body().setGravity(0);
						ships[i].body().setVelocity(gain.scale(-1));
						ships[i].body().setSpin(Vec3.ZERO);
					}
					case 5 -> was[i] = ships[i].velocity();
					case 15 -> {
						near(test, after + ": сила", FORCE, force(test, rods[i]), 1);
						same(test, after + ": разгон", gain, ships[i].velocity().subtract(was[i]), 0.005);
					}
					default -> {
					}
				}
			}
			if (t == 40) {
				Shipyard.anew(level);
				check(test, force(test, rods[0]) == 0, "движок новый, а сила прежняя");
			} else if (t == 80) {
				ServerConstructs.of(level).rest(ships[0]);
				check(test, force(test, rods[0]) == 0, "на диске, а тянет");
				ships[0] = (ServerConstruct) Construct.fetch(level, rods[0]);
			} else if (t == 96) {
				test.succeed();
			}
		});
	}

	/** Удерживают корабль — двигатель молчит, отпустили — тянет. Сел — снова молчит, а собрали из тех же блоков заново — тянет опять. */
	@GameTest(maxTicks = 300, skyAccess = true)
	public void an_engine_works_while_there_is_what_to_push(GameTestHelper test) {
		open(test);
		fill(test, 2, 3, 3, 4, 3, 3, Blocks.STONE_BRICKS);
		test.setBlock(3, 3, 3, Blocks.END_ROD.defaultBlockState().setValue(EndRodBlock.FACING, Direction.UP));
		ServerConstruct[] ship = {afloat(test, 2, 3, 3, 4, 3, 3)};
		BlockPos[] rod = {inYard(test, ship[0], 3, 3, 3)};
		int[] since = {0};
		play(test, t -> {
			switch (t) {
				case 8 -> {
					near(test, "летит", FORCE, force(test, rod[0]), 1);
					ship[0].body().setPinned(true);
				}
				case 12 -> {
					check(test, force(test, rod[0]) == 0 && ship[0].velocity().equals(Vec3.ZERO), "закреплён, а тянет %s", force(test, rod[0]));
					ship[0].body().setPinned(false);
				}
				case 18 -> {
					near(test, "отпустили", FORCE, force(test, rod[0]), 1);
					ship[0].body().setVelocity(Vec3.ZERO);
					land(test, ship[0]);
				}
				default -> {
				}
			}
			if (t > 18 && since[0] == 0 && !ship[0].exists()) {
				check(test, force(test, rod[0]) == 0, "сел, а тянет");
				BlockPos ashore = Shipyard.find(test, Blocks.END_ROD).getFirst();
				check(test, force(test, test.absolutePos(ashore)) == 0, "в мире, а тянет");
				ship[0] = Shipyard.launch(test, ashore.getX(), ashore.getY(), ashore.getZ());
				ship[0].body().setGravity(0);
				rod[0] = inYard(test, ship[0], ashore.getX(), ashore.getY(), ashore.getZ());
				since[0] = t;
			} else if (since[0] != 0 && t == since[0] + 10) {
				near(test, "собран заново", FORCE, force(test, rod[0]), 1);
				check(test, ship[0].velocity().y > 1, "собран заново, а скорость %s", ship[0].velocity());
				test.succeed();
			}
		});
	}

	private static void land(GameTestHelper test, ServerConstruct ship) {
		try {
			ship.land();
		} catch (AssemblyException refused) {
			throw test.assertionException(refused.reason());
		}
	}

	/** Шар держит столько килограммов при любом тяготении. */
	@GameTest(maxTicks = 100, skyAccess = true, environment = "dragonfly-test:light")
	public void kilograms_are_kilograms_in_any_gravity(GameTestHelper test) {
		test.setBlock(3, 4, 3, Blocks.LOOM);
		ServerConstruct ship = assemble(test, 3, 4, 3, 3, 4, 3);
		BlockPos loom = inYard(test, ship, 3, 4, 3);
		say(test, loom, Thrust.up().kilograms(ship.body().mass()));
		double[] high = {0};
		live(test, ship, t -> {
			if (t == 10) {
				high[0] = ship.frame().y;
				SettingsTest.set(test, Tuning.GRAVITY, 30);
			} else if (t == 30) {
				near(test, "сила", ship.mass() * FALL * 0.3, force(test, loom), ship.mass() * FALL * 0.3 / 16);
				near(test, "высота", high[0], ship.frame().y, 0.05);
				Clerk.set(test.getLevel().getServer(), Tuning.GRAVITY, 200);
			} else if (t == 60) {
				near(test, "сила", ship.mass() * FALL * 2, force(test, loom), ship.mass() * FALL * 2 / 16);
				near(test, "высота", high[0], ship.frame().y, 0.1);
				test.succeed();
			}
		});
	}

	/** Куда ни смотри нос, вперёд — это вперёд, вправо — вправо, а нос вверх — это вверх. */
	@GameTest(structure = WIDE, maxTicks = 320, skyAccess = true)
	public void every_word_of_the_helm_means_what_it_says(GameTestHelper test) {
		open(test);
		Map<Direction, ServerConstruct> ships = new HashMap<>();
		Map<Direction, BlockPos> looms = new HashMap<>();
		for (Direction bow : Direction.Plane.HORIZONTAL) {
			int at = 4 + 5 * bow.get2DDataValue();
			test.setBlock(at, 3, at, Blocks.LOOM);
			ServerConstruct ship = afloat(test, at, 3, at, at, 3, at);
			ships.put(bow, ship);
			looms.put(bow, inYard(test, ship, at, 3, at));
		}
		play(test, t -> {
			ships.forEach((bow, ship) -> {
				Vec3 ahead = bow.getUnitVec3(), right = bow.getClockWise().getUnitVec3();
				Helm still = Helm.facing(bow).forward(0).right(0).up(0).turn(0).pitch(0).roll(0);
				Vec3 spin = ship.turnToYard(ship.body().spin());
				switch (t) {
					case 1 -> order(test, looms.get(bow), still.forward(1).right(0.5).up(0.25));
					case 60 -> {
						same(test, bow + ", ход", ahead.add(right.scale(0.5)).add(0, 0.25, 0), ship.velocity(), 0.01);
						order(test, looms.get(bow), still.forward(-1).right(-0.5).up(-0.25));
					}
					case 120 -> {
						same(test, bow + ", назад", ahead.add(right.scale(0.5)).add(0, 0.25, 0).scale(-1), ship.velocity(), 0.01);
						order(test, looms.get(bow), still.turn(40));
					}
					case 160 -> {
						same(test, bow + ", поворот вправо", new Vec3(0, -40, 0), spin, 0.4);
						// скорость догоняет цель за полсекунды: за две секунды от блока с небольшим остаётся пятидесятая
						same(test, bow + ", стоит", Vec3.ZERO, ship.velocity(), 0.03);
						order(test, looms.get(bow), still.pitch(40));
					}
					case 200 -> {
						same(test, bow + ", нос вверх", right.scale(40), spin, 0.4);
						order(test, looms.get(bow), still.roll(40));
					}
					case 240 -> {
						same(test, bow + ", крен вправо", ahead.scale(40), spin, 0.4);
						order(test, looms.get(bow), Helm.facing(bow).level());
					}
					case 300 -> {
						same(test, bow + ", палуба ровно", new Vec3(0, 1, 0), ship.turnToWorld(new Vec3(0, 1, 0)), 0.01);
						// вокруг вертикали ему вертеться не запрещали
						check(test, ship.body().spin().horizontalDistance() < 1.5, "%s: палуба ровно, а качается: %s", bow, ship.body().spin());
					}
					default -> {
					}
				}
			});
			if (t == 300) {
				test.succeed();
			}
		});
	}

	/** Всё сразу на одном блоке: двигатели во все стороны, гироскоп и штурвал. */
	private static void order(GameTestHelper test, BlockPos loom, Helm helm) {
		Thrust any = Thrust.along(Direction.EAST).newtons(5000).steered(-1, 1);
		say(test, loom, Device.all(helm, any, Thrust.along(Direction.UP).newtons(5000).steered(-1, 1), Thrust.along(Direction.SOUTH).newtons(5000).steered(-1, 1), Gyro.of(5000)));
	}

	/** Корабль на четырёх винтах: плывёт, куда велено, палуба ровная, а вместе винты держат его вес. Слушается того, кто сказал последним. */
	@GameTest(structure = WIDE, maxTicks = 320, skyAccess = true)
	public void a_ship_obeys_the_last_word(GameTestHelper test) {
		open(test);
		fill(test, 9, 3, 12, 13, 3, 16, Blocks.OAK_PLANKS);
		int[][] corners = {{9, 12}, {13, 12}, {9, 16}, {13, 16}};
		for (int[] corner : corners) {
			test.setBlock(corner[0], 4, corner[1], Blocks.LOOM);
		}
		fill(test, 10, 4, 14, 12, 4, 14, Blocks.LOOM);
		ServerConstruct ship = assemble(test, 9, 3, 12, 13, 4, 16);
		BlockPos bridge = inYard(test, ship, 10, 4, 14), engine = inYard(test, ship, 11, 4, 14), stern = inYard(test, ship, 12, 4, 14);
		List<BlockPos> screws = new ArrayList<>();
		for (int[] corner : corners) {
			screws.add(inYard(test, ship, corner[0], 4, corner[1]));
		}
		screws.forEach(screw -> say(test, screw, Thrust.along(Direction.UP).newtons(120_000).inAir().steered()));
		say(test, engine, Device.all(Thrust.along(Direction.NORTH).newtons(60_000).steered(-1, 1), Gyro.of(100_000)));
		Helm hover = Helm.facing(Direction.NORTH).level().forward(0).right(0).up(0).turn(0);
		say(test, bridge, hover);
		double[] high = {0};
		live(test, ship, t -> {
			if (t == 40) {
				high[0] = ship.frame().y;
				double all = screws.stream().mapToDouble(screw -> force(test, screw)).sum();
				near(test, "винты вместе", ship.mass() * FALL, all, 4 * 120_000 / 16.0);
				check(test, force(test, bridge) == 0, "штурвал сам не тянет");
				say(test, bridge, hover.forward(2));
			} else if (t == 90) {
				same(test, "вперёд", new Vec3(0, 0, -2), ship.velocity(), 0.02);
				near(test, "высота", high[0], ship.frame().y, 0.05);
				say(test, stern, hover.forward(-1).turn(30));
			} else if (t == 100) {
				// первый повторил то же самое: это не новый приказ
				Devices.changed(test.getLevel(), bridge);
			} else if (t == 150) {
				near(test, "поворот по слову второго", -30, ship.body().spin().y, 0.3);
				near(test, "назад по его же слову", -1, ship.velocity().dot(ship.turnToWorld(new Vec3(0, 0, -1))), 0.02);
				same(test, "палуба ровно", new Vec3(0, 1, 0), ship.turnToWorld(new Vec3(0, 1, 0)), 0.01);
				say(test, stern, null);
			} else if (t == 210) {
				near(test, "снова слушается первого", 2, ship.velocity().dot(ship.turnToWorld(new Vec3(0, 0, -1))), 0.02);
				near(test, "и не вращается", 0, ship.body().spin().y, 0.3);
				say(test, bridge, null);
			} else if (t == 220) {
				check(test, screws.stream().allMatch(screw -> force(test, screw) == 0) && ship.velocity().y < -3, "никто не правит, а падает со скоростью %s", ship.velocity().y);
				test.succeed();
			}
		});
	}

	/** Лента просто на земле, без всякого корабля: ящик на ней разгоняется и едет вместе с ней, а встала она — встаёт и он. */
	@GameTest(maxTicks = 200, skyAccess = true)
	public void a_belt_on_the_ground_carries_a_crate(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		List<BlockPos> road = new ArrayList<>();
		for (int x = 1; x <= 6; x++) {
			road.add(test.absolutePos(new BlockPos(x, 1, 3)).immutable());
			SAID.put(road.getLast(), Surface.belt(Direction.EAST, 1));
			level.setBlockAndUpdate(road.getLast(), Blocks.LOOM.defaultBlockState());
		}
		fill(test, 1, 2, 3, 1, 2, 3, Blocks.OAK_PLANKS);
		ServerConstruct crate = assemble(test, 1, 2, 3, 1, 2, 3);
		double from = crate.body().center().x;
		live(test, crate, t -> {
			if (t == 40) {
				near(test, "скорость на ленте", 1, crate.velocity().x, 0.02);
				check(test, crate.body().center().x - from > 1.2, "уехал на %.2f", crate.body().center().x - from);
				road.forEach(pos -> {
					SAID.remove(pos);
					Devices.changed(level, pos);
				});
			} else if (t == 80) {
				near(test, "лента встала", 0, crate.velocity().length(), 0.01);
				test.succeed();
			}
		});
	}

	/** Корабль с лентами на днище едет по земле, как на гусеницах: низ ленты бежит назад. */
	@GameTest(maxTicks = 200, skyAccess = true)
	public void a_ship_rides_on_its_tracks(GameTestHelper test) {
		fill(test, 1, 1, 1, 7, 1, 6, Blocks.STONE_BRICKS);
		fill(test, 1, 2, 2, 3, 2, 4, Blocks.LOOM);
		ServerConstruct ship = assemble(test, 1, 2, 2, 3, 2, 4);
		double from = ship.body().center().x;
		live(test, ship, t -> {
			if (t == 10) {
				ship.cells().forEach(cell -> say(test, BlockPos.of(cell), Surface.belt(Direction.EAST, 1.5)));
			} else if (t == 40) {
				near(test, "ход", 1.5, ship.velocity().x, 0.05);
				check(test, ship.body().center().x - from > 1.5, "проехал %.2f", ship.body().center().x - from);
				test.succeed();
			}
		});
	}

	/** Где поле, а где его нет: проверки стоят рядом, и чужим кораблям оно не должно достаться. */
	private static final Map<BlockPos, Vec3> PULLS = new HashMap<>();

	static {
		Fields.pull((level, at) -> PULLS.entrySet().stream().filter(one -> Vec3.atCenterOf(one.getKey()).closerThan(at, 4)).map(Map.Entry::getValue).findFirst().orElse(Vec3.ZERO));
	}

	/** Поле мода тянет корабль, пока оно есть, а о другом измерении говорит датапак. */
	@GameTest(maxTicks = 80, skyAccess = true)
	public void a_field_pulls_the_ship(GameTestHelper test) {
		ServerLevel nether = test.getLevel().getServer().getLevel(Level.NETHER);
		near(test, "тяготение Незера", 0.5, Dimensions.of(nether).gravity(), 1e-9);
		same(test, "ветер Незера", new Vec3(3, 0, 0), Fields.windAt(nether, Vec3.ZERO), 1e-9);
		near(test, "а здесь обычное", 1, Dimensions.of(test.getLevel()).gravity(), 1e-9);
		BlockPos here = test.absolutePos(new BlockPos(3, 3, 3)).immutable();
		fill(test, 2, 3, 3, 4, 3, 3, Blocks.STONE_BRICKS);
		ServerConstruct ship = afloat(test, 2, 3, 3, 4, 3, 3);
		live(test, ship, t -> {
			if (t == 5) {
				PULLS.put(here, new Vec3(0, 2, 0));
			} else if (t == 26) {
				PULLS.remove(here);
			} else if (t == 40) {
				near(test, "секунда поля", 2, ship.velocity().y, 0.15);
				test.succeed();
			}
		});
	}

	/** Груз прибавляет кораблю ровно свой вес, а сломали блок — ушёл вместе с ним. */
	@GameTest(maxTicks = 80, skyAccess = true)
	public void ballast_weighs_what_it_says(GameTestHelper test) {
		fill(test, 2, 3, 3, 4, 3, 3, Blocks.STONE_BRICKS);
		test.setBlock(3, 4, 3, Blocks.LOOM);
		ServerConstruct ship = afloat(test, 2, 3, 3, 4, 4, 3);
		BlockPos yard = inYard(test, ship, 3, 4, 3);
		double[] own = {0};
		live(test, ship, t -> {
			if (t == 5) {
				own[0] = ship.mass();
				say(test, yard, Ballast.kilograms(1234).at(0.5, 2, 0.5).size(1, 3, 1));
			} else if (t == 10) {
				near(test, "с грузом", own[0] + 1234, ship.mass(), 0.5);
				say(test, yard, null);
			} else if (t == 15) {
				near(test, "без груза", own[0], ship.mass(), 0.01);
				say(test, yard, Ballast.kilograms(1234));
			} else if (t == 20) {
				test.getLevel().removeBlock(yard, false);
			} else if (t == 25) {
				near(test, "без блока", own[0] - Ballast.weight(Blocks.LOOM.defaultBlockState()), ship.mass(), 0.5);
				test.succeed();
			}
		});
	}

	/** Механизм поставил блок в пустоту рядом с кораблём: держаться ему не за что, и дальше он летит сам. А поставленный вплотную остаётся. */
	@GameTest(maxTicks = 80, skyAccess = true)
	public void a_block_set_in_the_void_flies_alone(GameTestHelper test) {
		fill(test, 2, 3, 3, 4, 3, 3, Blocks.STONE_BRICKS);
		ServerConstruct ship = afloat(test, 2, 3, 3, 4, 3, 3);
		ServerLevel level = test.getLevel();
		BlockPos edge = inYard(test, ship, 4, 3, 3);
		live(test, ship, t -> {
			if (t == 5) {
				level.setBlockAndUpdate(edge.above(), Blocks.STONE_BRICKS.defaultBlockState());
				level.setBlockAndUpdate(edge.above(4), Blocks.GOLD_BLOCK.defaultBlockState());
			} else if (t == 15) {
				check(test, level.getBlockState(edge.above()).is(Blocks.STONE_BRICKS), "сосед отвалился");
				check(test, level.getBlockState(edge.above(4)).isAir(), "висит ни на чём");
				Vec3 there = ship.toWorld(Vec3.atCenterOf(edge.above(4)));
				List<Construct> own = Construct.near(level, net.minecraft.world.phys.AABB.ofSize(there, 4, 4, 4)).stream().filter(one -> one != ship).toList();
				check(test, own.size() == 1, "отдельных кораблей %d", own.size());
				own.getFirst().remove();
				test.succeed();
			}
		});
	}

	/** Сказанное датапаком — то же самое, что сказанное кодом, до последней цифры. */
	@GameTest(maxTicks = 60, skyAccess = true)
	public void a_file_says_the_same_as_code(GameTestHelper test) {
		BlockState anchor = Blocks.RESPAWN_ANCHOR.defaultBlockState(), furnace = Blocks.BLAST_FURNACE.defaultBlockState().setValue(BlastFurnaceBlock.FACING, Direction.WEST);
		says(test, anchor, Thrust.up().inAir().kilograms(3000).power(0));
		says(test, anchor.setValue(BlockStateProperties.RESPAWN_ANCHOR_CHARGES, 1), Thrust.up().inAir().kilograms(3000).power(0.25));
		says(test, furnace);
		says(test, furnace.setValue(BlastFurnaceBlock.LIT, true), Thrust.along(Direction.EAST).newtons(0, 60_000).newtons(20, 30_000).newtons(35, 0).steered(-0.5, 1).at(0.5, 0.25, 0.5).twist(0.1),
				Gyro.of(5000).level());
		says(test, Blocks.PURPUR_PILLAR.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Z), Wing.across(Direction.SOUTH).area(12).aspect(4).rudder(20));
		// этот блок назван и кодом, и файлом: прав файл
		says(test, Blocks.SMOKER.defaultBlockState());
		fill(test, 2, 3, 3, 4, 3, 3, Blocks.STONE_BRICKS);
		test.setBlock(3, 4, 3, anchor.setValue(BlockStateProperties.RESPAWN_ANCHOR_CHARGES, 4));
		ServerConstruct ship = afloat(test, 2, 3, 3, 4, 4, 3);
		BlockPos yard = inYard(test, ship, 3, 4, 3);
		live(test, ship, t -> {
			if (t == 10) {
				near(test, "сила из файла", 3000 * FALL, force(test, yard), 3000 * FALL / 16);
				test.succeed();
			}
		});
	}

	static {
		Devices.define(Blocks.SMOKER, (level, pos, state) -> Thrust.up().newtons(1));
	}

	private static void says(GameTestHelper test, BlockState state, Device... wanted) {
		Block block = state.getBlock();
		List<?> now = DeviceBook.ask(test.getLevel(), BlockPos.ZERO, state);
		check(test, now.equals(List.of(wanted)), "%s: файл говорит %s, а код %s", block, now, List.of(wanted));
	}
}
