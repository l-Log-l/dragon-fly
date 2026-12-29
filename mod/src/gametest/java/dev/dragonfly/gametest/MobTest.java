package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.guest;
import static dev.dragonfly.gametest.Shipyard.inYard;
import static dev.dragonfly.gametest.Shipyard.launch;
import static dev.dragonfly.gametest.Shipyard.leave;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.open;
import static dev.dragonfly.gametest.Shipyard.play;
import static dev.dragonfly.gametest.Shipyard.put;
import static dev.dragonfly.gametest.Shipyard.steer;
import static dev.dragonfly.gametest.Shipyard.voyage;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.entity.Course;
import dev.dragonfly.entity.Figure;
import dev.dragonfly.entity.Hard;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.gametest.mixin.MobAccessor;
import dev.dragonfly.yard.Yard;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.OpenDoorGoal;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.util.LandRandomPos;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.entity.animal.feline.Cat;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

/** Мобы на кораблях: путь по палубе, причал, кровати, ульи, двери и хозяева. Сервер, без окна. */
public class MobTest {
	private static final int DECK = 3;

	/** Существо чужого мода: в его классе есть метод для рисования, а такого класса на сервере нет. */
	private static final class Painted extends Pig {
		Painted(Level level) {
			super(EntityType.PIG, level);
		}

		@SuppressWarnings("unused")
		public void draw(PoseStack pose) {
			pose.pushPose();
		}
	}

	/** Кто твёрдый, основа узнаёт, не трогая остальных методов: иначе сервер падал, едва такое существо появлялось. */
	@GameTest
	public void a_mob_that_knows_of_drawing_comes_to_the_server(GameTestHelper test) {
		Painted mob = new Painted(test.getLevel());
		mob.setPos(test.absoluteVec(new Vec3(2, 2, 2)));
		check(test, test.getLevel().addFreshEntity(mob), "существо не появилось");
		check(test, !Hard.is(mob), "о свинью стукаются");
		check(test, Hard.is(EntityType.SHULKER.create(test.getLevel(), EntitySpawnReason.COMMAND)), "сквозь шалкера проходят");
		mob.discard();
		test.succeed();
	}

	/** Палуба 12×9, поперёк — стена в два блока с проходом у дальнего края. */
	private static ServerConstruct maze(GameTestHelper test) {
		fill(test, 6, DECK, 7, 17, DECK, 15, Blocks.OAK_PLANKS);
		fill(test, 11, DECK + 1, 7, 11, DECK + 2, 13, Blocks.OAK_PLANKS);
		return launch(test, 6, DECK, 7);
	}

	/** Свинья, которая сама никуда не собирается: её отправляет проверка. */
	private static Mob walker(GameTestHelper test, double x, double y, double z) {
		return walker(test, EntityType.PIG, x, y, z);
	}

	private static Mob walker(GameTestHelper test, EntityType<? extends Mob> type, double x, double y, double z) {
		Mob mob = test.spawn(type, new Vec3(x, y, z));
		mob.removeAllGoals(goal -> true);
		mob.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(40);
		mob.getNavigation().updatePathfinderMaxVisitedNodes();
		return mob;
	}

	/** Отправляет в ту самую клетку: обычно игра останавливается, не дойдя до неё одного блока. */
	private static void send(GameTestHelper test, Mob mob, Vec3 to) {
		check(test, mob.getNavigation().moveTo(to.x, to.y, to.z, 0, 1), "путь не найден");
		Path path = mob.getNavigation().getPath();
		check(test, path.canReach(), "путь не ведёт до места: узлов %d, до цели %.0f", path.getNodeCount(), path.getDistToTarget());
	}

	private static double far(ServerConstruct deck, Mob mob, BlockPos cell) {
		return Figure.sole(deck, mob).distanceTo(Vec3.atBottomCenterOf(cell));
	}

	private static void aboard(GameTestHelper test, ServerConstruct deck, Mob mob, int t) {
		check(test, Ride.of(mob) != null && Ride.of(mob).host() == deck.id, "%s на тике %d уже не на корабле: %s", mob.getName().getString(), t, mob.position());
	}

	// по палубе

	/** Палуба ходит, кружится и качается, а свинья обходит стену так, будто она стоит. */
	@GameTest(structure = WIDE, maxTicks = 400)
	public void a_path_crosses_a_moving_deck(GameTestHelper test) {
		ServerConstruct deck = maze(test);
		BlockPos[] goal = {null};
		Mob[] pig = {null};
		voyage(test, deck, t -> {
			if (t == 2) {
				pig[0] = walker(test, 8.5, DECK + 1.02, 8.5);
				goal[0] = inYard(test, deck, 15, DECK + 1, 8);
			} else if (t == 40) {
				send(test, pig[0], Vec3.atBottomCenterOf(goal[0]));
			} else if (t > 40) {
				aboard(test, deck, pig[0], t);
				check(test, t < 380, "за %d тиков не дошла: осталось %.1f", t - 40, far(deck, pig[0], goal[0]));
				if (far(deck, pig[0], goal[0]) < 1.3) {
					System.out.printf("ПУТЬ: дошла за %d тиков%n", t - 40);
					pig[0].discard();
					test.succeed();
				}
			}
		});
	}

	/** То же на палубе, что повернулась и накренилась; и отправили её в точку мира в воздухе над тем же местом. */
	@GameTest(structure = WIDE, maxTicks = 400)
	public void a_path_crosses_a_heeled_deck(GameTestHelper test) {
		open(test);
		ServerConstruct deck = maze(test);
		BlockPos[] goal = {null};
		Mob[] pig = {null};
		live(test, deck, t -> {
			steer(test, deck, Vec3.ZERO, t > 10 && t <= 30 ? new Vec3(0.3, 0.7, 0) : Vec3.ZERO);
			if (t == 2) {
				goal[0] = inYard(test, deck, 15, DECK + 1, 8);
				pig[0] = walker(test, 8.5, DECK + 1.02, 8.5);
			} else if (t == 40) {
				check(test, deck.frame().upright() < 0.97, "палуба не накренилась: %.3f", deck.frame().upright());
				send(test, pig[0], deck.toWorld(Vec3.atCenterOf(goal[0]).add(0, 2, 0)));
			} else if (t > 40) {
				aboard(test, deck, pig[0], t);
				check(test, t < 380, "за %d тиков не дошла: осталось %.1f", t - 40, far(deck, pig[0], goal[0]));
				if (far(deck, pig[0], goal[0]) < 1.6) {
					pig[0].discard();
					test.succeed();
				}
			}
		});
	}

	/** Путь до места на той же палубе не ведёт за борт, даже если по земле ближе или по палубе не дойти вовсе. */
	@GameTest(structure = WIDE, maxTicks = 60)
	public void a_way_across_the_deck_stays_on_it(GameTestHelper test) {
		ServerConstruct deck = maze(test);
		Mob[] pigs = new Mob[3];
		live(test, deck, t -> {
			steer(test, deck, Vec3.ZERO, Vec3.ZERO);
			if (t == 2) {
				for (int i = 0; i < pigs.length; i++) {
					pigs[i] = walker(test, 8.5, DECK + 1.02, 7.6 + 2 * i);
					pigs[i].getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(16);
				}
			} else if (t == 20) {
				for (Mob pig : pigs) {
					Path path = pig.getNavigation().createPath(inYard(test, deck, 15, DECK + 1, 8), 0);
					check(test, path != null && path.getNodeCount() > 1, "пути нет");
					for (int i = 0; i < path.getNodeCount(); i++) {
						BlockPos node = path.getNodePos(i);
						check(test, Constructs.at(test.getLevel(), node) == deck && test.getLevel().getBlockState(node.below()).is(Blocks.OAK_PLANKS), "узел %d из %d — за бортом: %s", i, path.getNodeCount(), node.subtract(deck.zero));
					}
					pig.discard();
				}
				test.succeed();
			}
		});
	}

	/** Где корова решит погулять, решает она, но всякий раз это место на палубе. И сама она с летящего корабля не уходит. */
	@GameTest(structure = WIDE, maxTicks = 400)
	public void a_cow_stays_aboard(GameTestHelper test) {
		ServerConstruct deck = maze(test);
		Mob[] cow = {null};
		int[] walked = {0};
		voyage(test, deck, t -> {
			if (t == 2) {
				cow[0] = test.spawn(EntityType.COW, new Vec3(8.5, DECK + 1.02, 11.5));
			} else if (t == 30) {
				int found = 0;
				for (int i = 0; i < 50; i++) {
					Vec3 to = LandRandomPos.getPos((PathfinderMob) cow[0], 10, 7);
					if (to != null) {
						found++;
						check(test, Constructs.at(test.getLevel(), BlockPos.containing(to)) == deck, "корова собралась в %s", to);
						check(test, test.getLevel().getBlockState(BlockPos.containing(to).below()).is(Blocks.OAK_PLANKS), "под местом %s пусто", to);
					}
				}
				check(test, found > 2, "места нашлись %d раз из 50", found);
			} else if (t > 30) {
				aboard(test, deck, cow[0], t);
				if (t % 20 == 0 && cow[0].getNavigation().isDone()) {
					// большая часть мест, о которых она подумает, — за бортом
					Vec3 to = null;
					for (int i = 0; i < 20 && to == null; i++) {
						to = LandRandomPos.getPos((PathfinderMob) cow[0], 10, 1);
					}
					walked[0] += to != null && cow[0].getNavigation().moveTo(to.x, to.y, to.z, 1) ? 1 : 0;
				}
				if (t == 350) {
					check(test, walked[0] > 0, "корова никуда не ходила");
					cow[0].discard();
					test.succeed();
				}
			}
		});
	}

	/** Дверь каюты закрыта: тот, кто умеет их открывать, проходит, и дверь за ним закрывается. */
	@GameTest(structure = WIDE, environment = "dragonfly-test:night", maxTicks = 400)
	public void a_door_opens_on_a_moving_deck(GameTestHelper test) {
		fill(test, 6, DECK, 9, 17, DECK, 13, Blocks.OAK_PLANKS);
		fill(test, 11, DECK + 1, 9, 11, DECK + 2, 13, Blocks.OAK_PLANKS);
		test.setBlock(11, DECK + 1, 11, Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST));
		test.setBlock(11, DECK + 2, 11, Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST).setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
		ServerConstruct deck = launch(test, 6, DECK, 9);
		BlockPos[] goal = {null, null};
		Mob[] pig = {null};
		boolean[] opened = {false};
		voyage(test, deck, t -> {
			if (t == 2) {
				goal[0] = inYard(test, deck, 15, DECK + 1, 11);
				goal[1] = inYard(test, deck, 11, DECK + 1, 11);
				pig[0] = walker(test, EntityType.ZOMBIE, 8.5, DECK + 1.02, 11.5);
				pig[0].getNavigation().setCanOpenDoors(true);
				((MobAccessor) pig[0]).dragonfly$goals().addGoal(0, new OpenDoorGoal(pig[0], true));
			} else if (t == 40) {
				send(test, pig[0], Vec3.atBottomCenterOf(goal[0]));
			} else if (t > 40) {
				aboard(test, deck, pig[0], t);
				boolean open = test.getLevel().getBlockState(goal[1]).getValue(DoorBlock.OPEN);
				opened[0] |= open;
				check(test, t < 380, "за %d тиков не прошла: дверь %s, осталось %.1f", t - 40, opened[0] ? "открывалась" : "не открылась", far(deck, pig[0], goal[0]));
				if (far(deck, pig[0], goal[0]) < 1.3 && !open) {
					check(test, opened[0], "прошла сквозь закрытую дверь");
					pig[0].discard();
					test.succeed();
				}
			}
		});
	}

	// причал

	/** Причал на высоте палубы, корабль рядом: чуть повёрнут и чуть выше. */
	private static ServerConstruct moored(GameTestHelper test) {
		fill(test, 0, 0, 0, 23, 0, 23, Blocks.STONE);
		fill(test, 0, 1, 4, 9, DECK, 19, Blocks.STONE);
		fill(test, 11, DECK, 8, 18, DECK, 15, Blocks.OAK_PLANKS);
		return launch(test, 11, DECK, 8);
	}

	/** С причала на борт и обратно: клетки корабля и берега не совпадают ни по высоте, ни по углу. */
	@GameTest(structure = WIDE, maxTicks = 700)
	public void a_pig_boards_and_goes_ashore(GameTestHelper test) {
		open(test);
		ServerConstruct ship = moored(test);
		BlockPos[] goal = {null};
		Vec3 shore = test.absoluteVec(new Vec3(3.5, DECK + 1, 11.5));
		Mob[] pig = {null};
		int[] stage = {0};
		live(test, ship, t -> {
			steer(test, ship, t > 5 && t <= 25 ? new Vec3(0, 0.3, 0) : Vec3.ZERO, t > 5 && t <= 25 ? new Vec3(0, 0.2, 0) : Vec3.ZERO);
			if (t == 2) {
				goal[0] = inYard(test, ship, 16, DECK + 1, 12);
				pig[0] = walker(test, 3.5, DECK + 1.02, 11.5);
			} else if (t == 40) {
				send(test, pig[0], Vec3.atBottomCenterOf(goal[0]));
			} else if (t > 40 && stage[0] == 0) {
				check(test, t < 340, "не поднялась на борт: осталось %.1f, стоит %s", far(ship, pig[0], goal[0]), pig[0].position().subtract(test.absoluteVec(Vec3.ZERO)));
				if (far(ship, pig[0], goal[0]) < 1.3) {
					System.out.printf("ПРИЧАЛ: на борту за %d тиков%n", t - 40);
					stage[0] = t;
				}
			} else if (stage[0] > 0 && t == stage[0] + 20) {
				send(test, pig[0], shore);
			} else if (stage[0] > 0 && t > stage[0] + 20) {
				check(test, t < stage[0] + 340, "не сошла на берег: осталось %.1f", pig[0].position().distanceTo(shore));
				if (pig[0].position().distanceTo(shore) < 1.3) {
					System.out.printf("ПРИЧАЛ: на берегу за %d тиков%n", t - stage[0] - 20);
					pig[0].discard();
					test.succeed();
				}
			}
		});
	}

	/** Корпус стоит на дороге: на земле его обходят, а не упираются в борт. */
	@GameTest(structure = WIDE, maxTicks = 400)
	public void a_hull_is_an_obstacle(GameTestHelper test) {
		open(test);
		fill(test, 0, 0, 0, 23, 0, 23, Blocks.STONE);
		fill(test, 11, 1, 8, 12, 3, 14, Blocks.OAK_PLANKS);
		ServerConstruct hull = launch(test, 11, 1, 8);
		Vec3 there = test.absoluteVec(new Vec3(17.5, 1, 11.5));
		Mob[] pig = {null};
		live(test, hull, t -> {
			steer(test, hull, t > 5 && t <= 25 ? new Vec3(0, 0.1, 0) : Vec3.ZERO, t > 5 && t <= 25 ? new Vec3(0, 0.4, 0) : Vec3.ZERO);
			if (t == 2) {
				pig[0] = walker(test, 6.5, 1.02, 11.5);
			} else if (t == 40) {
				send(test, pig[0], there);
			} else if (t > 40) {
				check(test, t < 380, "не обошла: осталось %.1f, стоит %s", pig[0].position().distanceTo(there), pig[0].position().subtract(test.absoluteVec(Vec3.ZERO)));
				if (pig[0].position().distanceTo(there) < 1.3) {
					pig[0].discard();
					test.succeed();
				}
			}
		});
	}

	/** Зомби с причала добирается до игрока на борту и бьёт его. */
	@GameTest(structure = WIDE, environment = "dragonfly-test:night", maxTicks = 500)
	public void a_zombie_boards_a_ship(GameTestHelper test) {
		open(test);
		ServerConstruct ship = moored(test);
		ServerPlayer player = guest(test, GameType.SURVIVAL);
		put(player, test.absoluteVec(new Vec3(16.5, DECK + 1.02, 12.5)));
		Zombie[] zombie = {null};
		live(test, ship, t -> {
			steer(test, ship, t > 5 && t <= 25 ? new Vec3(0, 0.3, 0) : Vec3.ZERO, t > 5 && t <= 25 ? new Vec3(0, 0.2, 0) : Vec3.ZERO);
			player.connection.tick();
			if (t == 40) {
				zombie[0] = test.spawn(EntityType.ZOMBIE, new Vec3(3.5, DECK + 1.02, 11.5));
				zombie[0].setTarget(player);
			} else if (t > 40) {
				check(test, t < 480, "зомби не достал игрока: стоит %s, путь %s", zombie[0].position().subtract(test.absoluteVec(Vec3.ZERO)), zombie[0].getNavigation().getPath());
				if (player.getHealth() < player.getMaxHealth()) {
					aboard(test, ship, zombie[0], t);
					System.out.printf("АБОРДАЖ: достал за %d тиков%n", t - 40);
					zombie[0].discard();
					leave(player);
					test.succeed();
				}
			}
		});
	}

	// свои дела

	/** Каюта с кроватью; голова её — у стены. */
	private static ServerConstruct bedroom(GameTestHelper test) {
		fill(test, 7, DECK, 8, 15, DECK, 14, Blocks.OAK_PLANKS);
		for (BedPart part : BedPart.values()) {
			test.setBlock(part == BedPart.HEAD ? 14 : 13, DECK + 1, 11, Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.EAST).setValue(BedBlock.PART, part));
		}
		return launch(test, 7, DECK, 8);
	}

	/** Житель находит кровать на летящем корабле, занимает её, ложится и спит вместе с кораблём, а проснувшись, стоит на палубе. */
	@GameTest(structure = WIDE, environment = "dragonfly-test:night", maxTicks = 700)
	public void a_villager_sleeps_aboard(GameTestHelper test) {
		ServerConstruct ship = bedroom(test);
		Villager[] villager = {null};
		BlockPos[] bed = {null};
		int[] asleep = {0};
		voyage(test, ship, t -> {
			if (t == 2) {
				bed[0] = inYard(test, ship, 14, DECK + 1, 11);
				villager[0] = test.spawn(EntityType.VILLAGER, new Vec3(8.5, DECK + 1.02, 9.5));
			}
			if (t < 4) {
				return;
			}
			aboard(test, ship, villager[0], t);
			if (asleep[0] == 0) {
				check(test, t < 560, "не лёг: дом %s, стоит %s", villager[0].getBrain().getMemory(MemoryModuleType.HOME), ship.toYard(villager[0].position()).subtract(Vec3.atLowerCornerOf(bed[0])));
				if (villager[0].isSleeping()) {
					check(test, villager[0].getSleepingPos().orElseThrow().equals(bed[0]), "спит в %s", villager[0].getSleepingPos());
					System.out.printf("СОН: лёг через %d тиков%n", t);
					asleep[0] = t;
				}
			} else if (t < asleep[0] + 100) {
				check(test, villager[0].isSleeping(), "проснулся через %d тиков", t - asleep[0]);
				check(test, far(ship, villager[0], bed[0]) < 0.8, "спит не в кровати, а в %.2f от неё", far(ship, villager[0], bed[0]));
			} else if (t == asleep[0] + 100) {
				villager[0].stopSleeping();
			} else if (t == asleep[0] + 110) {
				double off = far(ship, villager[0], bed[0]);
				check(test, off < 3, "проснулся в %.1f от кровати", off);
				villager[0].discard();
				test.succeed();
			}
		});
	}

	/** Кошка садится на сундук корабля. */
	@GameTest(structure = WIDE, maxTicks = 1000)
	public void a_cat_sits_on_a_chest(GameTestHelper test) {
		fill(test, 7, DECK, 8, 15, DECK, 14, Blocks.OAK_PLANKS);
		test.setBlock(13, DECK + 1, 11, Blocks.CHEST);
		ServerConstruct ship = launch(test, 7, DECK, 8);
		ServerPlayer owner = guest(test, GameType.CREATIVE);
		put(owner, test.absoluteVec(new Vec3(8.5, DECK + 1.02, 12.5)));
		Cat[] cat = {null};
		BlockPos[] chest = {null};
		voyage(test, ship, t -> {
			owner.connection.tick();
			if (t == 2) {
				chest[0] = inYard(test, ship, 13, DECK + 1, 11);
				cat[0] = test.spawn(EntityType.CAT, new Vec3(9.5, DECK + 1.02, 9.5));
				cat[0].tame(owner);
				cat[0].setOrderedToSit(false);
			} else if (t > 4) {
				aboard(test, ship, cat[0], t);
				check(test, t < 980, "не села: стоит в %.1f от сундука", far(ship, cat[0], chest[0].above()));
				if (cat[0].isInSittingPose() && far(ship, cat[0], chest[0].above()) < 0.8) {
					System.out.printf("КОШКА: села через %d тиков%n", t);
					cat[0].discard();
					leave(owner);
					test.succeed();
				}
			}
		});
	}

	/** Хозяин улетел, а волк остался на земле: он переносится к нему на палубу и летит дальше вместе с ним. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 400)
	public void a_wolf_joins_its_master_in_the_sky(GameTestHelper test) {
		open(test);
		fill(test, 0, 0, 0, 23, 0, 23, Blocks.STONE);
		fill(test, 14, DECK, 14, 20, DECK, 20, Blocks.OAK_PLANKS);
		ServerConstruct ship = launch(test, 14, DECK, 14);
		ServerPlayer owner = guest(test, GameType.CREATIVE);
		put(owner, test.absoluteVec(new Vec3(17.5, DECK + 1.02, 17.5)));
		Wolf[] wolf = {null};
		int[] aboard = {0};
		live(test, ship, t -> {
			steer(test, ship, t > 10 && t <= 90 ? new Vec3(0, 3, 0) : Vec3.ZERO, t > 10 ? new Vec3(0, 0.5, 0) : Vec3.ZERO);
			owner.connection.tick();
			if (t == 2) {
				wolf[0] = test.spawn(EntityType.WOLF, new Vec3(3.5, 1.02, 3.5));
				wolf[0].tame(owner);
				wolf[0].setOrderedToSit(false);
			} else if (t > 4) {
				check(test, !Yard.contains(wolf[0].getX()), "волк во дворе");
				boolean on = Ride.of(wolf[0]) != null && Ride.of(wolf[0]).host() == ship.id;
				check(test, aboard[0] == 0 || on, "через %d тиков волк упал с корабля", t - aboard[0]);
				check(test, t < 300 || on, "волк не догнал хозяина: он в %s", wolf[0].position().subtract(owner.position()));
				if (on && aboard[0] == 0) {
					System.out.printf("ВОЛК: на борту через %d тиков%n", t);
					aboard[0] = t;
				}
				if (aboard[0] > 0 && t > aboard[0] + 60) {
					wolf[0].discard();
					leave(owner);
					test.succeed();
				}
			}
		});
	}

	/** Пчела ночью ищет улей и находит его на корабле. */
	@GameTest(structure = WIDE, environment = "dragonfly-test:night", maxTicks = 700)
	public void a_bee_finds_a_hive_aboard(GameTestHelper test) {
		fill(test, 7, DECK, 8, 15, DECK, 14, Blocks.OAK_PLANKS);
		test.setBlock(13, DECK + 1, 11, Blocks.BEEHIVE);
		ServerConstruct ship = launch(test, 7, DECK, 8);
		Bee[] bee = {null};
		BlockPos[] hive = {null};
		voyage(test, ship, t -> {
			if (t == 2) {
				hive[0] = inYard(test, ship, 13, DECK + 1, 11);
				bee[0] = test.spawn(EntityType.BEE, new Vec3(8.5, DECK + 1.5, 9.5));
			} else if (t > 4) {
				int inside = ((BeehiveBlockEntity) test.getLevel().getBlockEntity(hive[0])).getOccupantCount();
				check(test, t < 680, "не залетела: улей %s, она в %.1f от него", bee[0].getHivePos(), far(ship, bee[0], hive[0]));
				if (inside == 1) {
					System.out.printf("ПЧЕЛА: в улье через %d тиков%n", t);
					test.succeed();
				}
			}
		});
	}

	// цена

	private static double cost(Supplier<Path> search) {
		for (int i = 0; i < 300; i++) {
			search.get();
		}
		long start = System.nanoTime();
		for (int i = 0; i < 300; i++) {
			search.get();
		}
		return (System.nanoTime() - start) / 300e3;
	}

	/** Во сколько обходится поиск пути, когда рядом корабль: столько же клеток, но чужие надо ещё найти. */
	@GameTest(structure = WIDE, maxTicks = 200)
	public void a_search_near_ships_is_cheap(GameTestHelper test) {
		open(test);
		fill(test, 0, 0, 0, 23, 0, 23, Blocks.STONE);
		fill(test, 11, 1, 4, 11, 3, 18, Blocks.OAK_PLANKS);
		Mob pig = walker(test, 6.5, 1.02, 11.5);
		BlockPos there = test.absolutePos(new BlockPos(16, 1, 11));
		int[] nodes = {0, 0};
		double[] plain = {0};
		ServerConstruct[] hull = {null};
		play(test, t -> {
			if (t == 10) {
				plain[0] = cost(() -> count(pig, there, nodes, 0));
				hull[0] = launch(test, 11, 1, 4);
			} else if (t > 10) {
				steer(test, hull[0], Vec3.ZERO, Vec3.ZERO);
			}
			if (t == 20) {
				double near = cost(() -> count(pig, there, nodes, 1));
				pig.discard();
				System.out.printf("ПОИСК ПУТИ, мкс: стена мира %.0f (узлов %d), стена корабля %.0f (узлов %d)%n", plain[0], nodes[0], near, nodes[1]);
				check(test, nodes[0] > 5 && nodes[1] > 5, "пути нет");
				check(test, near < plain[0] * 3 + 200, "поиск рядом с кораблём %.0f мкс, без него %.0f", near, plain[0]);
				test.succeed();
			}
		});
	}

	private static Path count(Mob mob, BlockPos to, int[] nodes, int slot) {
		mob.getNavigation().stop();
		Path path = mob.getNavigation().createPath(to, 0);
		nodes[slot] = path == null ? -1 : path.getNodeCount();
		return path;
	}

	/** Клетка под мобом и под тем, кого он ищет, — одна и та же мера: место на палубе. */
	@GameTest(structure = WIDE, maxTicks = 100)
	public void a_place_is_a_cell_of_the_deck(GameTestHelper test) {
		ServerConstruct deck = maze(test);
		Mob[] pig = {null};
		live(test, deck, t -> {
			steer(test, deck, Vec3.ZERO, Vec3.ZERO);
			if (t == 2) {
				pig[0] = walker(test, 8.5, DECK + 1.02, 8.5);
			} else if (t == 20) {
				BlockPos cell = Course.place(pig[0]);
				check(test, cell.equals(inYard(test, deck, 8, DECK + 1, 8)), "клетка %s", cell);
				BlockPos world = pig[0].blockPosition();
				check(test, !Yard.contains(world), "сама она во дворе");
				check(test, cell.distSqr(world) < 2 && world.distSqr(cell) < 2 && cell.distManhattan(world) <= 1, "между клетками %f и %d", cell.distSqr(world), cell.distManhattan(world));
				check(test, Vec3.atCenterOf(cell).distanceTo(pig[0].position()) < 1, "до точки %f", Vec3.atCenterOf(cell).distanceTo(pig[0].position()));
				check(test, test.getLevel().getBlockState(cell.below()).is(Blocks.OAK_PLANKS), "под клеткой не доски");
				pig[0].discard();
				test.succeed();
			}
		});
	}
}
