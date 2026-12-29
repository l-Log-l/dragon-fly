package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.assemble;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.inYard;
import static dev.dragonfly.gametest.Shipyard.launch;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.near;
import static dev.dragonfly.gametest.Shipyard.only;

import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.Blueprint;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.physics.Hook;
import dev.dragonfly.api.physics.Joint;
import dev.dragonfly.api.physics.Joint.Plan;
import dev.dragonfly.api.physics.Loss;
import dev.dragonfly.api.physics.Motor;
import dev.dragonfly.api.physics.Way;
import dev.dragonfly.construct.Placement;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;

/** Соединения глазами мода: построенное на петле, ползуне и сварке движется, как задумано, и ничего не забывает. */
public class JointTest {
	private static final double FALL = 9.81;
	/** О чьей пропаже моды услышали и отчего она. */
	private static final Map<UUID, List<Loss>> LOST = new HashMap<>();

	static {
		Joint.GONE.register((joint, why) -> LOST.computeIfAbsent(joint.uuid(), id -> new ArrayList<>()).add(why));
	}

	private static BlockPos at(GameTestHelper test, int x, int y, int z) {
		return test.absolutePos(new BlockPos(x, y, z));
	}

	private static Hook block(GameTestHelper test, int x, int y, int z, Direction... sides) {
		return Hook.block(at(test, x, y, z), sides);
	}

	/** Стоит ли блок конструкции там, где в клетке проверки стоял бы вот этот. */
	private static void stands(GameTestHelper test, String what, Construct construct, BlockPos yard, int x, int y, int z, double error) {
		Vec3 there = Vec3.atCenterOf(at(test, x, y, z)), now = construct.toWorld(yard);
		check(test, there.distanceTo(now) <= error, "%s: от места %s, где ждали, до него %.4f", what, new BlockPos(x, y, z), there.distanceTo(now));
	}

	private static void lost(GameTestHelper test, Joint joint, Loss... why) {
		check(test, List.of(why).equals(LOST.getOrDefault(joint.uuid(), List.of())), "о пропаже сказано %s, а не %s", LOST.get(joint.uuid()), List.of(why));
	}

	private static Set<Construct> set(Construct... all) {
		return new HashSet<>(List.of(all));
	}

	private interface Risky {
		Construct run() throws AssemblyException;
	}

	private static ServerConstruct must(GameTestHelper test, Risky what) {
		try {
			return Shipyard.adopt(test, (ServerConstruct) what.run());
		} catch (AssemblyException refused) {
			throw test.assertionException(refused.reason());
		}
	}

	// как движутся

	/** Дверь на ребре столба распахивается ровно на столько, на сколько велели, и так же закрывается. Держит петля ровно её вес. */
	@GameTest(maxTicks = 200, skyAccess = true)
	public void a_door_opens_on_the_edge_of_its_post(GameTestHelper test) {
		fill(test, 2, 1, 4, 2, 4, 4, Blocks.STONE_BRICKS);
		fill(test, 3, 2, 4, 5, 3, 4, Blocks.OAK_PLANKS);
		Joint hinge = Joint.hinge(block(test, 2, 2, 4, Direction.EAST, Direction.NORTH), block(test, 3, 2, 4), Direction.UP)
				.range(0, 110).motor(Motor.reach(90, 180)).add(test.getLevel());
		check(test, hinge.exists() && !hinge.works() && hinge.position() == 0, "дверь ещё стоит в мире, а петля уже работает");
		ServerConstruct door = assemble(test, 3, 2, 4, 5, 3, 4);
		BlockPos edge = inYard(test, door, 5, 2, 4), leaf = inYard(test, door, 3, 2, 4);
		live(test, door, t -> {
			lost(test, hinge);
			// такой же мотор, какой уже стоит, ничего не меняет и двери не будит
			hinge.motor(Motor.reach(t < 60 ? 90 : 0, 180));
			if (t == 2) {
				check(test, hinge.works() && leaf.equals(hinge.b().pos()) && at(test, 2, 2, 4).equals(hinge.a().pos()), "держится за %s и %s", hinge.a(), hinge.b());
				check(test, Joint.at(test.getLevel(), leaf).equals(List.of(hinge)) && Joint.of(door).equals(List.of(hinge)) && Joint.get(test.getLevel(), hinge.uuid()) == hinge, "петлю не найти");
				check(test, door.connected().equals(List.of(door)), "мир — не спутник, а соединена с %s", door.connected());
			} else if (t == 59) {
				near(test, "открыта", 90, hinge.position(), 0.1);
				stands(test, "край", door, edge, 3, 2, 1, 0.01);
				near(test, "вес", door.mass() * FALL, hinge.force(), door.mass() * FALL * 0.01);
			} else if (t == 130) {
				near(test, "закрыта", 0, hinge.position(), 0.1);
				stands(test, "край", door, edge, 5, 2, 4, 0.01);
				check(test, door.asleep(), "закрытая дверь не спит");
				lost(test, hinge);
				test.succeed();
			}
		});
	}

	/** Рука ведёт корабль за край к идущей цели, поворачивает и держит ровно; перестали звать — он падает. */
	@GameTest(maxTicks = 200, structure = WIDE, skyAccess = true)
	public void a_hand_leads_a_ship(GameTestHelper test) {
		fill(test, 3, 1, 3, 7, 1, 4, Blocks.OAK_PLANKS);
		ServerConstruct ship = assemble(test, 3, 1, 3, 7, 1, 4);
		BlockPos edge = inYard(test, ship, 3, 1, 3);
		Vec3 goal = Vec3.atCenterOf(at(test, 8, 5, 8));
		Quaterniond turn = new Quaterniond().rotateY(1).rotateX(0.3);
		live(test, ship, t -> {
			if (t <= 100) {
				Vec3 now = goal.add(t * 0.05, 0, 0);
				ship.body().lead(Vec3.atCenterOf(edge), now, turn, 40);
				if (t > 60) {
					double off = ship.toWorld(edge).distanceTo(now), left = Math.toDegrees(ship.turn().difference(turn, new Quaterniond()).angle());
					check(test, off < 0.15 && Math.min(left, 360 - left) < 1, "на тике %d в %.3f от цели, недовернул %.2f°", t, off, Math.min(left, 360 - left));
				}
			} else if (t == 110) {
				check(test, ship.velocity().y < -2, "отпустили, а не падает: %s", ship.velocity());
				test.succeed();
			}
		});
	}

	/** Стыковка: оси назвали сами, и соединение стягивает корабли крючок к крючку. А потом один становится частью другого вместе с грузом и свиньёй. */
	@GameTest(maxTicks = 160, skyAccess = true)
	public void a_ship_docks_and_becomes_part_of_the_other(GameTestHelper test) {
		fill(test, 1, 3, 1, 3, 3, 3, Blocks.OAK_PLANKS);
		fill(test, 5, 4, 5, 6, 4, 6, Blocks.SPRUCE_PLANKS);
		test.setBlock(5, 5, 5, Blocks.CHEST);
		((ChestBlockEntity) test.getLevel().getBlockEntity(at(test, 5, 5, 5))).setItem(3, new ItemStack(Items.DIAMOND, 7));
		ServerConstruct host = assemble(test, 1, 3, 1, 3, 3, 3), guest = assemble(test, 5, 4, 5, 6, 5, 6);
		host.body().setGravity(0);
		guest.body().setGravity(0);
		BlockPos gate = inYard(test, host, 3, 3, 2), nose = inYard(test, guest, 5, 4, 6), chest = inYard(test, guest, 5, 5, 5), deck = inYard(test, guest, 6, 4, 5);
		Mob pig = test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(1.5, 1.01, 6.5));
		// пристать гость должен южной гранью, то есть повернувшись на четверть
		Plan plan = Joint.custom(Hook.block(gate, Direction.EAST), Hook.block(nose, Direction.SOUTH)).axes(null, new Quaterniond().rotateY(Math.PI / 2)).passing();
		for (Way way : Way.values()) {
			plan.motor(way, Motor.spring(0, 1.5, 1));
		}
		Joint dock = plan.add(test.getLevel());
		live(test, host, t -> {
			if (t == 80) {
				Vec3 on = guest.toWorld(deck);
				pig.teleportTo(on.x, on.y + 0.52, on.z);
			} else if (t == 100) {
				check(test, dock.works() && Math.abs(dock.position(Way.X)) < 0.02 && Math.abs(dock.position(Way.TURN_Y)) < 0.5, "не сошлись: %.3f блока, %.2f°", dock.position(Way.X), dock.position(Way.TURN_Y));
				// свинья шире блока: она может стоять и на стыке
				check(test, Construct.under(pig) != null, "свинья не на палубе");
				Vec3 was = guest.toWorld(chest), stood = pig.position();
				double mass = host.body().mass() + guest.body().mass();
				BlockPos there = BlockPos.containing(host.toYard(guest.toWorld(nose)));
				Rotation turn = Rotation.CLOCKWISE_90;
				BlockPos box = new BlockPos(new Placement(nose, turn, there).of(chest));
				try {
					guest.place(nose, there, turn);
				} catch (AssemblyException refused) {
					throw test.assertionException(refused.reason());
				}
				check(test, !guest.exists() && host.cells().size() == 9 + 5, "блоков %d", host.cells().size());
				check(test, host.level().getBlockEntity(box) instanceof ChestBlockEntity one && one.getItem(3).getCount() == 7, "в сундуке пусто");
				check(test, host.toWorld(box).distanceTo(was) < 0.05, "сундук прыгнул на %.3f", host.toWorld(box).distanceTo(was));
				check(test, Construct.under(pig) == host && pig.position().distanceTo(stood) < 0.05, "свинья не там: %s", pig.position().subtract(stood));
				near(test, "вес", mass, 1, mass);
			} else if (t == 104) {
				check(test, host.velocity().length() < 0.2 && Construct.under(pig) == host, "после стыковки дёрнулся: %s", host.velocity());
				check(test, !dock.works(), "держит корабль за самого себя");
				test.succeed();
			}
		});
	}

	/** О косяк, на котором дверь висит, она не заклинит, хоть и повешена посередине. А в дальний упрётся, пока соединению не велят его не замечать. */
	@GameTest(maxTicks = 80, skyAccess = true)
	public void a_door_passes_the_jamb_it_hangs_on(GameTestHelper test) {
		fill(test, 2, 1, 4, 2, 6, 4, Blocks.STONE_BRICKS);
		for (int y = 2; y <= 6; y += 2) {
			fill(test, 3, y, 4, 4, y, 4, Blocks.OAK_PLANKS);
		}
		test.setBlock(5, 2, 4, Blocks.STONE_BRICKS);
		test.setBlock(5, 6, 4, Blocks.STONE_BRICKS);
		Joint stuck = Joint.hinge(block(test, 2, 2, 4, Direction.EAST), block(test, 3, 2, 4), Direction.UP).motor(Motor.reach(90, 180)).add(test.getLevel());
		Joint free = Joint.hinge(block(test, 2, 4, 4, Direction.EAST), block(test, 3, 4, 4), Direction.UP).motor(Motor.reach(90, 180)).add(test.getLevel());
		Joint blind = Joint.hinge(block(test, 2, 6, 4, Direction.EAST), block(test, 3, 6, 4), Direction.UP).motor(Motor.reach(90, 180)).collide(false).add(test.getLevel());
		ServerConstruct one = assemble(test, 3, 2, 4, 4, 2, 4), two = assemble(test, 3, 4, 4, 4, 4, 4), three = assemble(test, 3, 6, 4, 4, 6, 4);
		live(test, one, t -> {
			if (t == 50) {
				check(test, two.exists() && three.exists() && stuck.works() && free.works() && blind.works(), "двери не пережили открывания");
				check(test, Math.abs(stuck.position()) < 5, "дверь прошла сквозь дальний косяк: %.2f", stuck.position());
				near(test, "открыта", 90, free.position(), 0.1);
				near(test, "открыта сквозь дальний косяк", 90, blind.position(), 0.1);
				test.succeed();
			}
		});
	}

	/** Лифт приезжает на этаж, встаёт и засыпает, а с грузом едет туда же. */
	@GameTest(maxTicks = 260, skyAccess = true)
	public void a_lift_stops_at_its_floor(GameTestHelper test) {
		Shipyard.floor(test);
		fill(test, 2, 1, 2, 4, 1, 4, Blocks.OAK_PLANKS);
		ServerConstruct lift = assemble(test, 2, 1, 2, 4, 1, 4);
		BlockPos middle = inYard(test, lift, 3, 1, 3);
		Joint slider = Joint.slider(block(test, 3, 0, 3, Direction.UP), Hook.block(middle), Direction.UP).range(0, 4).motor(Motor.reach(3, 4)).add(test.getLevel());
		live(test, lift, t -> {
			if (t == 100) {
				near(test, "этаж", 3, slider.position(), 2e-3);
				stands(test, "площадка", lift, middle, 3, 4, 3, 2e-3);
				near(test, "вес", lift.mass() * FALL, slider.force(), lift.mass() * FALL * 0.01);
				check(test, lift.asleep(), "стоит, а не спит");
				// сверху ставят груз, вдвое тяжелее самого лифта
				test.getLevel().setBlockAndUpdate(middle.above(), Blocks.STONE_BRICKS.defaultBlockState());
				slider.motor(Motor.reach(1, 4));
			} else if (t == 200) {
				near(test, "этаж с грузом", 1, slider.position(), 2e-3);
				near(test, "вес с грузом", lift.mass() * FALL, slider.force(), lift.mass() * FALL * 0.01);
				test.succeed();
			}
		});
	}

	/** Пружину задают тем, как она качается, поэтому под своим весом тяжёлое проседает так же, как лёгкое: на g/(2πf)². */
	@GameTest(maxTicks = 160, skyAccess = true)
	public void a_spring_treats_light_and_heavy_alike(GameTestHelper test) {
		test.setBlock(2, 4, 3, Blocks.OAK_PLANKS);
		test.setBlock(5, 4, 3, Blocks.IRON_BLOCK);
		ServerConstruct light = assemble(test, 2, 4, 3, 2, 4, 3), heavy = assemble(test, 5, 4, 3, 5, 4, 3);
		Joint one = spring(test, light, 2), two = spring(test, heavy, 5);
		double sag = FALL / Math.pow(2 * Math.PI, 2);
		double[] low = {0, 0};
		live(test, light, t -> {
			low[0] = Math.min(low[0], one.position());
			low[1] = Math.min(low[1], two.position());
			if (t == 120) {
				check(test, heavy.mass() > light.mass() * 5, "весят почти одинаково: %.0f и %.0f", light.mass(), heavy.mass());
				near(test, "лёгкий просел", -sag, one.position(), 2e-3);
				near(test, "тяжёлый просел", -sag, two.position(), 2e-3);
				// с затуханием 0,3 качнётся ниже на exp(−π·0,3/√(1−0,3²)) — на 37 %
				near(test, "лёгкий качнулся", -sag * 1.372, low[0], sag * 0.03);
				near(test, "тяжёлый качнулся", -sag * 1.372, low[1], sag * 0.03);
				test.succeed();
			}
		});
	}

	private static Joint spring(GameTestHelper test, ServerConstruct load, int x) {
		return Joint.slider(Hook.air(Vec3.atCenterOf(at(test, x, 6, 3))), Hook.block(inYard(test, load, x, 4, 3)), Direction.UP).motor(Motor.spring(0, 1, 0.3)).add(test.getLevel());
	}

	/** У своего соединения движется только то, что отпустили: везёт вдоль одной оси, падает вдоль другой, а вбок и в поворот — ни на волос. */
	@GameTest(maxTicks = 60, skyAccess = true)
	public void only_what_is_let_loose_moves(GameTestHelper test) {
		fill(test, 1, 5, 3, 2, 5, 3, Blocks.OAK_PLANKS);
		ServerConstruct cart = assemble(test, 1, 5, 3, 2, 5, 3);
		Joint own = Joint.custom(Hook.air(Vec3.atCenterOf(at(test, 1, 7, 3))), Hook.block(inYard(test, cart, 1, 5, 3)))
				.motor(Way.X, Motor.speed(2)).range(Way.Y, -1.5, Double.POSITIVE_INFINITY).add(test.getLevel());
		live(test, cart, t -> {
			if (t == 35) {
				check(test, own.position(Way.X) > 2.5 && own.position(Way.X) < 3.6, "вдоль проехал %.3f", own.position(Way.X));
				near(test, "упал до предела", -1.5, own.position(Way.Y), 0.01);
				for (Way way : List.of(Way.Z, Way.TURN_X, Way.TURN_Y, Way.TURN_Z)) {
					near(test, "заперто " + way, 0, own.position(way), 0.02);
				}
				near(test, "скорость", 2, cart.velocity().x, 0.02);
				own.motor(Way.X, Motor.speed(0));
			} else if (t == 50) {
				near(test, "тормоз", 0, cart.velocity().length(), 1e-3);
				test.succeed();
			}
		});
	}

	// чем кончаются

	/** Сварка держит, пока хватает прочности. Лопнула — сказала об этом, а половины остались при своём. */
	@GameTest(maxTicks = 80, skyAccess = true)
	public void a_weld_holds_what_it_can(GameTestHelper test) {
		fill(test, 1, 5, 3, 6, 5, 3, Blocks.STONE_BRICKS);
		test.setBlock(1, 4, 3, Blocks.IRON_BLOCK);
		test.setBlock(6, 4, 3, Blocks.IRON_BLOCK);
		ServerConstruct beam = assemble(test, 1, 5, 3, 6, 5, 3), good = assemble(test, 1, 4, 3, 1, 4, 3), bad = assemble(test, 6, 4, 3, 6, 4, 3);
		beam.body().setPinned(true);
		double[] weight = {0};
		Joint[] welds = {null, null};
		live(test, beam, t -> {
			if (t == 1) {
				weight[0] = good.body().mass() * FALL;
				welds[0] = Joint.weld(Hook.block(inYard(test, beam, 1, 5, 3), Direction.DOWN), Hook.block(only(good))).strength(weight[0] * 5).add(test.getLevel());
				welds[1] = Joint.weld(Hook.block(inYard(test, beam, 6, 5, 3), Direction.DOWN), Hook.block(only(bad))).strength(weight[0] * 0.5).add(test.getLevel());
				check(test, welds[0].works() && welds[1].works(), "сварка не взялась");
				check(test, set(beam, good, bad).equals(new HashSet<>(good.connected())), "соединены %s", good.connected());
			} else if (t == 20) {
				check(test, !welds[1].exists() && !welds[1].works() && welds[1].force() == 0, "слабая выдержала");
				lost(test, welds[1], Loss.BROKEN);
				lost(test, welds[0]);
				check(test, bad.exists() && bad.velocity().y < -5, "груз не упал: %s", bad.velocity());
				check(test, set(beam, good).equals(new HashSet<>(beam.connected())), "соединены %s", beam.connected());
				near(test, "сильная держит", weight[0], welds[0].force(), weight[0] * 0.01);
				good.body().applyForce(new Vec3(0, -4.5 * weight[0], 0));
			} else if (t == 23) {
				lost(test, welds[0], Loss.BROKEN);
				test.succeed();
			}
		});
	}

	/** Блок сменился другим — соединение держится. Блока не стало — и соединения тоже, а висевшее на нём падает. */
	@GameTest(maxTicks = 60, skyAccess = true)
	public void no_block_no_joint(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		test.setBlock(3, 6, 3, Blocks.STONE_BRICKS);
		test.setBlock(3, 5, 3, Blocks.OAK_PLANKS);
		BlockPos hook = at(test, 3, 6, 3);
		ServerConstruct lamp = assemble(test, 3, 5, 3, 3, 5, 3);
		Joint ball = Joint.ball(Hook.block(hook, Direction.DOWN), Hook.block(only(lamp))).add(level);
		Joint second = Joint.weld(Hook.block(only(lamp)), Hook.block(hook)).add(level);
		live(test, lamp, t -> {
			if (t == 5) {
				level.removeBlock(hook, false);
				level.setBlockAndUpdate(hook, Blocks.OAK_LOG.defaultBlockState());
			} else if (t == 8) {
				check(test, ball.works() && second.works() && Joint.at(level, hook).size() == 2, "блок заменили другим, а соединений %d", Joint.at(level, hook).size());
				second.remove();
				second.remove();
				lost(test, second, Loss.REMOVED);
				level.setBlockAndUpdate(hook, Blocks.WATER.defaultBlockState());
			} else if (t == 10) {
				level.removeBlock(hook, false);
				check(test, !ball.exists() && !ball.works() && Joint.get(level, ball.uuid()) == null && Joint.at(level, hook).isEmpty() && Joint.of(lamp).isEmpty(), "за воду держится %s", ball);
				lost(test, ball, Loss.UNHOOKED);
				check(test, lamp.velocity().y < -0.2, "лампа не падает: %s", lamp.velocity());
				test.succeed();
			}
		});
	}

	/** Держаться не за что — соединения не выйдет. Это не ошибка мода: блок могли сломать за миг до того. */
	@GameTest(maxTicks = 20)
	public void nothing_to_hold_nothing_to_join(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		test.setBlock(3, 3, 3, Blocks.OAK_PLANKS);
		Joint joint = Joint.hinge(block(test, 3, 3, 3), block(test, 5, 3, 3), Direction.UP).add(level);
		check(test, !joint.exists() && !joint.works() && joint.position() == 0 && joint.force() == 0 && Joint.get(level, joint.uuid()) == null, "соединилось с воздухом: %s", joint);
		joint.motor(Motor.speed(5));
		joint.remove();
		Joint far = Joint.weld(block(test, 3, 3, 3), Hook.block(at(test, 3, 3, 3).offset(100_000, 0, 0))).add(level);
		check(test, !far.exists() && Joint.at(level, at(test, 3, 3, 3)).isEmpty(), "соединилось с незагруженным");
		lost(test, joint);
		lost(test, far);
		test.succeed();
	}

	// что они помнят

	/** Колесо помнит все свои обороты: и полежав на диске, раскрутится обратно ровно на столько. */
	@GameTest(maxTicks = 400, skyAccess = true)
	public void a_wheel_remembers_its_turns(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 2, 3, 3, 4, 5, 3, Blocks.OAK_PLANKS);
		ServerConstruct wheel = assemble(test, 2, 3, 3, 4, 5, 3);
		Joint axle = Joint.hinge(Hook.air(Vec3.atCenterOf(at(test, 3, 4, 3))), Hook.block(inYard(test, wheel, 3, 4, 3)), Direction.SOUTH).motor(Motor.speed(360)).add(level);
		double[] turned = {0};
		int[] back = {0};
		live(test, wheel, t -> {
			if (t == 50) {
				turned[0] = axle.position();
				check(test, turned[0] > 700 && turned[0] < 900, "за две с половиной секунды накрутило %.1f", turned[0]);
				ServerConstructs.of(level).rest(wheel);
				check(test, axle.exists() && !axle.works() && axle.position() == turned[0], "на диске на колесе %.1f, а было %.1f", axle.position(), turned[0]);
				axle.motor(Motor.speed(0));
			} else if (t > 60 && back[0] == 0) {
				if (ServerConstructs.of(level).summon(wheel.uuid(), true) != null && axle.works()) {
					// вернулось с той же скоростью, какой уходило, и пока тормозит, проедет ещё немного, но не целый оборот
					near(test, "после диска", turned[0], axle.position(), 40);
					axle.motor(Motor.reach(0, 720));
					back[0] = t;
				}
			} else if (back[0] > 0 && t == back[0] + 15) {
				check(test, axle.position() > 150 && axle.position() < turned[0] - 90, "раскрутилось до %.1f", axle.position());
			} else if (back[0] > 0 && t == back[0] + 90) {
				near(test, "раскрутилось", 0, axle.position(), 0.1);
				lost(test, axle);
				test.succeed();
			}
		});
	}

	/** Соединённые ложатся на диск и встают вместе, а кто загрузился раньше, ждёт остальных на месте. */
	@GameTest(maxTicks = 300, skyAccess = true)
	public void a_company_wakes_together(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		ServerConstructs constructs = ServerConstructs.of(level);
		fill(test, 1, 6, 3, 5, 6, 3, Blocks.OAK_PLANKS);
		test.setBlock(5, 3, 3, Blocks.IRON_BLOCK);
		ServerConstruct beam = assemble(test, 1, 6, 3, 5, 6, 3), load = assemble(test, 5, 3, 3, 5, 3, 3);
		// балка держится за мир, а груз — за балку
		Joint root = Joint.weld(Hook.air(Vec3.atCenterOf(at(test, 1, 6, 3))), Hook.block(inYard(test, beam, 1, 6, 3))).add(level);
		Joint rod = Joint.weld(Hook.block(inYard(test, beam, 5, 6, 3)), Hook.block(only(load))).add(level);
		BlockPos there = only(load);
		int[] back = {0};
		live(test, beam, t -> {
			if (t == 20) {
				check(test, root.works() && rod.works(), "не соединились");
				stands(test, "груз", load, there, 5, 3, 3, 0.02);
				constructs.rest(load);
				constructs.rest(beam);
				check(test, !root.works() && !rod.works() && root.exists() && rod.exists(), "на диске ещё работают");
			} else if (t > 30) {
				// зовут одну. Загрузятся они порознь, но ни одна не сдвинется раньше, чем соединится с остальными
				Construct one = constructs.summon(beam.uuid(), true);
				Construct other = Construct.get(level, load.uuid());
				if (one != null) {
					stands(test, "балка после диска", one, root.b().pos(), 1, 6, 3, 0.02);
				}
				if (other != null) {
					stands(test, "груз после диска", other, there, 5, 3, 3, 0.02);
				}
				if (rod.works() && root.works() && back[0]++ == 30) {
					check(test, set(one, other).equals(new HashSet<>(other.connected())), "соединены %s", other.connected());
					near(test, "держит", other.body().mass() * FALL, rod.force(), other.body().mass() * FALL * 0.01);
					lost(test, rod);
					test.succeed();
				}
			}
		});
	}

	/** Конец едет за своим блоком: столб собрали, разделили, посадили — а створка всё висит на том же месте. */
	@GameTest(maxTicks = 300, skyAccess = true)
	public void hooks_follow_their_blocks(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 2, 1, 4, 2, 4, 4, Blocks.STONE_BRICKS);
		fill(test, 3, 3, 4, 4, 3, 4, Blocks.OAK_PLANKS);
		BlockPos hook = at(test, 2, 3, 4);
		Joint hinge = Joint.hinge(Hook.block(hook, Direction.EAST, Direction.NORTH), block(test, 3, 3, 4), Direction.UP).motor(Motor.reach(90, 180)).add(level);
		ServerConstruct leaf = assemble(test, 3, 3, 4, 4, 3, 4);
		BlockPos edge = inYard(test, leaf, 4, 3, 4);
		ServerConstruct[] post = {null, null};
		int[] landed = {0};
		live(test, leaf, t -> {
			if (t >= 45) {
				near(test, "угол", 90, hinge.position(), 0.3);
				stands(test, "край", leaf, edge, 3, 3, 2, 0.03);
			}
			if (t == 50) {
				post[0] = launch(test, 2, 1, 4);
				post[0].body().setPinned(true);
				check(test, inYard(test, post[0], 2, 3, 4).equals(hinge.a().pos()), "столб собрали, а петля держится за %s", hinge.a());
			} else if (t == 60) {
				check(test, hinge.works() && set(post[0], leaf).equals(new HashSet<>(post[0].connected())), "соединены %s", post[0].connected());
				post[1] = must(test, () -> post[0].split(List.of(inYard(test, post[0], 2, 3, 4), inYard(test, post[0], 2, 4, 4))));
				post[1].body().setPinned(true);
				check(test, inYard(test, post[1], 2, 3, 4).equals(hinge.a().pos()), "столб разделили, а петля держится за %s", hinge.a());
			} else if (t == 70) {
				check(test, hinge.works() && set(post[1], leaf).equals(new HashSet<>(leaf.connected())) && post[0].connected().equals(List.of(post[0])), "соединены %s и %s", leaf.connected(), post[0].connected());
				must(test, () -> {
					post[1].land();
					return post[1];
				});
			} else if (t > 70 && !post[1].exists() && landed[0]++ == 10) {
				check(test, hinge.works() && hook.equals(hinge.a().pos()), "кусок сел, а петля держится за %s", hinge.a());
				lost(test, hinge);
				test.succeed();
			}
		});
	}

	/** Корабль сел, повёрнутый на четверть, — ось петли повернулась вместе с ним: створка не шелохнулась и опускается туда же. */
	@GameTest(maxTicks = 300, skyAccess = true)
	public void a_joint_turns_with_the_ship_it_lands_with(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		Blueprint plank = new Blueprint();
		for (int x = 0; x < 2; x++) {
			plank.set(new BlockPos(x, 0, 0), Blocks.OAK_PLANKS.defaultBlockState());
		}
		// на четверть против часовой: что у чертежа на восток, в мире — на север
		Quaterniond turn = new Quaterniond().rotateY(Math.PI / 2);
		ServerConstruct ship = must(test, () -> Construct.build(level, plank, middle(test, 3, 5, 5), turn));
		ServerConstruct flap = must(test, () -> Construct.build(level, plank, middle(test, 3, 5, 3), turn));
		// закреплённый висит, и гнётся только створка
		ship.body().setPinned(true);
		flap.body().setGravity(0);
		BlockPos[] ends = {null, null};
		Joint[] hinge = {null};
		int[] landed = {0};
		Vec3[] was = {null};
		live(test, ship, t -> {
			if (t == 2) {
				ends[0] = BlockPos.containing(ship.toYard(Vec3.atCenterOf(at(test, 3, 5, 4))));
				ends[1] = BlockPos.containing(flap.toYard(Vec3.atCenterOf(at(test, 3, 5, 2))));
				BlockPos near = BlockPos.containing(flap.toYard(Vec3.atCenterOf(at(test, 3, 5, 3))));
				// ось — собственная ось корабля: у чертежа она на юг, а в мире теперь на восток
				hinge[0] = Joint.hinge(Hook.block(ends[0], Direction.EAST, Direction.UP), Hook.block(near), Direction.SOUTH).range(-80, 80).motor(Motor.reach(-30, 60)).add(level);
				check(test, hinge[0].exists(), "держаться не за что: %s", hinge[0]);
			} else if (t == 50) {
				near(test, "угол", -30, hinge[0].position(), 0.2);
				was[0] = flap.toWorld(ends[1]);
				check(test, was[0].y < Vec3.atCenterOf(at(test, 3, 5, 2)).y - 0.5, "створка не опустилась: %s", was[0]);
				must(test, () -> {
					ship.land();
					return ship;
				});
			} else if (t > 50 && !ship.exists() && landed[0]++ == 10) {
				check(test, at(test, 3, 5, 4).equals(hinge[0].a().pos()) && hinge[0].works(), "корабль сел, а петля держится за %s", hinge[0].a());
				near(test, "угол после посадки", -30, hinge[0].position(), 0.5);
				check(test, was[0].distanceTo(flap.toWorld(ends[1])) < 0.03, "створка сдвинулась на %.3f", was[0].distanceTo(flap.toWorld(ends[1])));
				hinge[0].motor(Motor.reach(-60, 60));
			} else if (landed[0] == 60) {
				landed[0]++;
				near(test, "угол", -60, hinge[0].position(), 0.2);
				Vec3 now = flap.toWorld(ends[1]);
				// 1,5·sin a + 0,5·cos a: было 30°, стало 60°
				near(test, "опустилась", 0.366, was[0].y - now.y, 0.01);
				check(test, Math.abs(now.x - was[0].x) < 0.01, "ушла вбок: было %s, стало %s", was[0], now);
				lost(test, hinge[0]);
				test.succeed();
			} else if (landed[0] > 11) {
				landed[0]++;
			}
		});
	}

	private static Vec3 middle(GameTestHelper test, int x, int y, int z) {
		return Vec3.atCenterOf(at(test, x, y, z));
	}

	/** Пока обе половины — одно целое, соединение ждёт. Разделились — заработало. */
	@GameTest(maxTicks = 100, skyAccess = true)
	public void two_ends_on_one_ship_wait(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 1, 5, 3, 4, 5, 3, Blocks.OAK_PLANKS);
		ServerConstruct ship = assemble(test, 1, 5, 3, 4, 5, 3);
		ship.body().setGravity(0);
		Joint slider = Joint.slider(Hook.block(inYard(test, ship, 2, 5, 3)), Hook.block(inYard(test, ship, 3, 5, 3)), Direction.EAST).motor(Motor.reach(2, 4)).add(level);
		ServerConstruct[] half = {null};
		live(test, ship, t -> {
			if (t == 5) {
				check(test, slider.exists() && !slider.works() && slider.position() == 0 && ship.connected().equals(List.of(ship)) && Joint.of(ship).equals(List.of(slider)), "работает на одном теле: %s", slider);
				half[0] = must(test, () -> ship.split(List.of(inYard(test, ship, 3, 5, 3), inYard(test, ship, 4, 5, 3))));
			} else if (t == 60) {
				check(test, slider.works() && set(ship, half[0]).equals(new HashSet<>(ship.connected())), "соединены %s", ship.connected());
				near(test, "разошлись", 2, slider.position(), 2e-3);
				near(test, "на два блока", 4, half[0].body().center().distanceTo(ship.body().center()), 5e-3);
				test.succeed();
			}
		});
	}

	/** Движок собрали заново с чистого листа — соединения в нём снова все, и углы те же. */
	@GameTest(maxTicks = 120, skyAccess = true, environment = "dragonfly-test:anew")
	public void a_new_engine_learns_the_joints(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 2, 3, 3, 4, 5, 3, Blocks.OAK_PLANKS);
		test.setBlock(6, 5, 3, Blocks.STONE_BRICKS);
		test.setBlock(6, 4, 3, Blocks.OAK_PLANKS);
		ServerConstruct wheel = assemble(test, 2, 3, 3, 4, 5, 3), lamp = assemble(test, 6, 4, 3, 6, 4, 3);
		Joint axle = Joint.hinge(Hook.air(Vec3.atCenterOf(at(test, 3, 4, 3))), Hook.block(inYard(test, wheel, 3, 4, 3)), Direction.SOUTH).motor(Motor.reach(500, 720)).add(level);
		Joint weld = Joint.weld(block(test, 6, 5, 3), Hook.block(only(lamp))).add(level);
		live(test, wheel, t -> {
			if (t == 70) {
				near(test, "до", 500, axle.position(), 0.2);
				Shipyard.anew(level);
			} else if (t > 70) {
				check(test, axle.works() && weld.works(), "новый движок о них не знает");
				near(test, "после", 500, axle.position(), 0.5);
				if (t == 90) {
					near(test, "лампа держится", lamp.mass() * FALL, weld.force(), lamp.mass() * FALL * 0.01);
					lost(test, axle);
					test.succeed();
				}
			}
		});
	}
}
