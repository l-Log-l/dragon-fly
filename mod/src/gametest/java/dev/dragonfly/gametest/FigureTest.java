package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.guest;
import static dev.dragonfly.gametest.Shipyard.inYard;
import static dev.dragonfly.gametest.Shipyard.launch;
import static dev.dragonfly.gametest.Shipyard.leave;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.near;
import static dev.dragonfly.gametest.Shipyard.open;
import static dev.dragonfly.gametest.Shipyard.put;
import static dev.dragonfly.gametest.Shipyard.steer;
import static dev.dragonfly.gametest.Shipyard.voyage;

import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.entity.Figure;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.gametest.mixin.PlayerAccessor;
import java.util.function.IntConsumer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Коробка существа среди блоков накренённого корабля: проёмы, потолки, стены и края ему впору так же, как на земле. Сервер, без окна. */
public class FigureTest {
	private static final int DECK = 3;

	/** Корабль стоит десять тиков, за двадцать поворачивается и кренится, а дальше так и висит. */
	private static void heel(GameTestHelper test, ServerConstruct ship, Vec3 turn, IntConsumer script) {
		open(test);
		live(test, ship, t -> {
			steer(test, ship, Vec3.ZERO, t > 10 && t <= 30 ? turn : Vec3.ZERO);
			script.accept(t);
		});
	}

	/** Высота подошвы над полом палубы. */
	private static double height(ServerConstruct ship, Entity entity) {
		return Figure.sole(ship, entity).y - ship.zero.getY() - ship.box().minY - 1;
	}

	/** Ставит игрока подошвой на это место двора. */
	private static void stand(ServerPlayer player, ServerConstruct ship, Vec3 sole) {
		put(player, Figure.feet(ship, player, sole.add(0, 0.002, 0)));
	}

	/** Коридор шириной в блок и высотой в два, с поворотом: зомби ростом 1,95 проходит его насквозь, как бы корабль ни накренился. */
	@GameTest(structure = WIDE, environment = "dragonfly-test:night", maxTicks = 500)
	public void a_heeled_passage_is_wide_enough(GameTestHelper test) {
		fill(test, 4, DECK, 9, 14, DECK + 3, 17, Blocks.OAK_PLANKS);
		fill(test, 5, DECK + 1, 10, 13, DECK + 2, 10, Blocks.AIR);
		fill(test, 13, DECK + 1, 10, 13, DECK + 2, 16, Blocks.AIR);
		ServerConstruct ship = launch(test, 4, DECK, 9);
		Zombie[] zombie = {null};
		BlockPos[] goal = {null};
		heel(test, ship, new Vec3(0.35, 0.6, 0.25), t -> {
			if (t == 2) {
				goal[0] = inYard(test, ship, 13, DECK + 1, 16);
				zombie[0] = test.spawn(EntityType.ZOMBIE, new Vec3(5.5, DECK + 1.02, 10.5));
				zombie[0].removeAllGoals(one -> true);
			} else if (t == 40) {
				check(test, ship.frame().upright() < 0.93, "корабль не накренился: %.3f", ship.frame().upright());
				check(test, zombie[0].getNavigation().moveTo(goal[0].getX() + 0.5, goal[0].getY(), goal[0].getZ() + 0.5, 0, 1), "пути нет");
				Path path = zombie[0].getNavigation().getPath();
				check(test, path.canReach(), "путь не доходит на %.0f", path.getDistToTarget());
			} else if (t > 40) {
				Vec3 sole = Figure.sole(ship, zombie[0]);
				check(test, Ride.host(zombie[0]) == ship && Math.abs(height(ship, zombie[0])) < 0.05, "тик %d: зомби на высоте %.3f", t, height(ship, zombie[0]));
				double far = sole.distanceTo(Vec3.atBottomCenterOf(goal[0]));
				check(test, t < 460, "застрял: осталось %.1f, он в %s", far, sole.subtract(Vec3.atLowerCornerOf(goal[0])));
				if (far < 0.8) {
					System.out.printf("КОРИДОР: прошёл за %d тиков, крен %.0f°%n", t - 40, Math.toDegrees(Math.acos(ship.frame().upright())));
					zombie[0].discard();
					test.succeed();
				}
			}
		});
	}

	/** Телёнок вырос на летящем корабле: игра ищет корове место, и место это — на палубе, а не под ней. */
	@GameTest(structure = WIDE, maxTicks = 200)
	public void a_calf_grows_up_on_deck(GameTestHelper test) {
		fill(test, 7, DECK, 7, 15, DECK, 15, Blocks.OAK_PLANKS);
		fill(test, 7, DECK + 1, 7, 7, DECK + 3, 15, Blocks.OAK_PLANKS);
		ServerConstruct ship = launch(test, 7, DECK, 7);
		Cow[] cows = {null, null};
		voyage(test, ship, t -> {
			if (t == 2) {
				for (int i = 0; i < 2; i++) {
					cows[i] = test.spawnWithNoFreeWill(EntityType.COW, new Vec3(i == 0 ? 11.5 : 8.25, DECK + 1.02, 11.5));
					cows[i].setBaby(true);
				}
			} else if (t == 60) {
				for (Cow cow : cows) {
					cow.setBaby(false);
				}
			} else if (t > 60) {
				for (Cow cow : cows) {
					check(test, Ride.host(cow) == ship && Ride.of(cow).onConstruct(), "через %d тиков корова не на палубе: высота %.2f", t - 60, height(ship, cow));
					check(test, Math.abs(height(ship, cow)) < 0.02, "через %d тиков корова на высоте %.3f", t - 60, height(ship, cow));
				}
			}
			if (t == 100) {
				double wall = Figure.of(ship, cows[1]).minX - inYard(test, ship, 0, 0, 0).getX();
				check(test, cows[1].getBbWidth() > 0.8 && ship.box().move(ship.zero).minX + 1 < Figure.of(ship, cows[1]).minX + 0.01, "корова выросла в стену: %.2f", wall);
				for (Cow cow : cows) {
					cow.discard();
				}
				test.succeed();
			}
		});
	}

	/** Крадущийся останавливается у края накренённой палубы, откуда бы ни шёл, а вдоль края и посреди палубы идёт свободно. */
	@GameTest(structure = WIDE, maxTicks = 100)
	public void a_sneaker_stops_at_any_edge(GameTestHelper test) {
		fill(test, 8, DECK, 8, 12, DECK, 12, Blocks.OAK_PLANKS);
		ServerConstruct ship = launch(test, 8, DECK, 8);
		ServerPlayer player = guest(test, GameType.SURVIVAL);
		put(player, test.absoluteVec(new Vec3(10.5, DECK + 1.02, 10.5)));
		heel(test, ship, new Vec3(0.4, 0.6, 0.2), t -> {
			player.connection.tick();
			if (t != 40) {
				return;
			}
			check(test, ship.frame().upright() < 0.92, "палуба не накренилась: %.3f", ship.frame().upright());
			AABB deck = ship.box().move(ship.zero);
			player.setShiftKeyDown(true);
			int stopped = 0, free = 0;
			for (int i = 0; i < 9; i++) {
				// девять мест от середины до самых краёв: дальше 0,3 за край подошва уже ни на чём не стоит
				double x = Math.min(deck.minX + 2.5 + (i % 3) * 1.3, deck.maxX + 0.25), z = Math.min(deck.minZ + 2.5 + (i / 3) * 1.3, deck.maxZ + 0.25);
				stand(player, ship, new Vec3(x, deck.maxY, z));
				player.setOnGround(true);
				check(test, Ride.host(player) == ship, "игрок не на палубе");
				Vec3 from = Figure.sole(ship, player);
				near(test, "стоит там, куда поставили", 0, from.distanceTo(new Vec3(x, deck.maxY, z)), 0.01);
				for (int angle = 0; angle < 360; angle += 15) {
					Vec3 way = new Vec3(0.25 * Math.cos(Math.toRadians(angle)), -0.0784, 0.25 * Math.sin(Math.toRadians(angle)));
					Vec3 safe = ((PlayerAccessor) player).dragonfly$sneak(way, MoverType.SELF);
					Vec3 asked = from.add(ship.frame().turnIn(way)), to = from.add(ship.frame().turnIn(safe));
					check(test, over(deck, to) < 0.3, "с %s под углом %d° сошёл с края на %.3f", from.subtract(deck.getMinPosition()), angle, over(deck, to));
					if (over(deck, asked) < 0.299) {
						free++;
						check(test, safe.equals(way), "под углом %d° остановлен посреди палубы: вместо %s — %s", angle, way, safe);
					} else {
						stopped++;
						check(test, !safe.equals(way), "под углом %d° не остановлен у края", angle);
						// вдоль края он идёт дальше, как и на земле
						Vec3 along = ship.frame().turnIn(way), left = ship.frame().turnIn(safe);
						check(test, Math.abs(left.x) <= Math.abs(along.x) + 1e-9 && Math.abs(left.z) <= Math.abs(along.z) + 1e-9, "у края ускорился: %s вместо %s", left, along);
					}
				}
			}
			check(test, stopped > 20 && free > 60, "у края %d раз, свободно %d", stopped, free);
			leave(player);
			test.succeed();
		});
	}

	/** На сколько середина подошвы вышла за край. */
	private static double over(AABB deck, Vec3 sole) {
		return Math.max(Math.max(deck.minX - sole.x, sole.x - deck.maxX), Math.max(deck.minZ - sole.z, sole.z - deck.maxZ));
	}

	/** Стена нависла над палубой: глаза, рисуемые отвесно, оказались бы внутри неё. А они перед ней — и взгляд, и выстрел оттуда же. */
	@GameTest(structure = WIDE, environment = "dragonfly-test:night", maxTicks = 100)
	public void eyes_stay_out_of_a_leaning_wall(GameTestHelper test) {
		fill(test, 6, DECK, 7, 14, DECK, 13, Blocks.OAK_PLANKS);
		fill(test, 10, DECK + 1, 7, 10, DECK + 4, 13, Blocks.OAK_PLANKS);
		ServerConstruct ship = launch(test, 6, DECK, 7);
		ServerPlayer player = guest(test, GameType.SURVIVAL);
		put(player, test.absoluteVec(new Vec3(12.5, DECK + 1.02, 10.5)));
		// палуба опускается к игроку: стена, что слева от него, наклоняется к нему
		heel(test, ship, new Vec3(0, 0, -0.45), t -> {
			player.connection.tick();
			if (t != 40) {
				return;
			}
			check(test, ship.frame().upright() < 0.92, "корабль не накренился: %.3f", ship.frame().upright());
			AABB deck = ship.box().move(ship.zero);
			double wall = deck.minX + 5;
			for (int side = -1; side <= 1; side += 2) {
				// сначала под нависшей стеной, потом по другую её сторону: там она отклонилась от игрока
				double face = side > 0 ? wall : wall - 1;
				stand(player, ship, new Vec3(face + side * 0.3, deck.minY + 1, deck.minZ + 3.5));
				Vec3 plumb = new Vec3(player.getX(), player.getEyeY(), player.getZ()), eye = player.getEyePosition();
				double before = (ship.toYard(plumb).x - face) * side, after = (ship.toYard(eye).x - face) * side;
				boolean leans = before < 0.1;
				if (leans) {
					near(test, "глаза перед стеной", 0.1, after, 1e-6);
					check(test, before < -0.1, "отвесно они и не вошли бы в стену: %.3f", before);
					check(test, ship.toYard(eye).y > deck.minY + 1 + 1.2, "глаза опустились к полу");
				} else {
					check(test, eye.equals(plumb), "на открытом месте глаза сдвинулись на %s", eye.subtract(plumb));
				}
				Snowball ball = Projectile.spawnProjectile(new Snowball(test.getLevel(), player, new ItemStack(Items.SNOWBALL)), test.getLevel(), new ItemStack(Items.SNOWBALL));
				double shot = (ship.toYard(ball.position()).x - face) * side;
				check(test, shot > 0.09, "снежок родился в стене: %.3f", shot);
				ball.discard();
				Zombie[] zombies = {zombie(ship, test, new Vec3(wall + 1.5, deck.minY + 1, deck.minZ + 5.5)), zombie(ship, test, new Vec3(wall - 2.5, deck.minY + 1, deck.minZ + 5.5))};
				check(test, zombies[side > 0 ? 0 : 1].hasLineOfSight(player), "зомби рядом не видит игрока, %s", leans ? "что под стеной" : "что у стены");
				check(test, !zombies[side > 0 ? 1 : 0].hasLineOfSight(player), "зомби видит игрока сквозь стену, %s", leans ? "под ней" : "у неё");
				zombies[0].discard();
				zombies[1].discard();
			}
			leave(player);
			test.succeed();
		});
	}

	private static Zombie zombie(ServerConstruct ship, GameTestHelper test, Vec3 sole) {
		Zombie zombie = test.spawnWithNoFreeWill(EntityType.ZOMBIE, new Vec3(1, 1, 1));
		Vec3 at = Figure.feet(ship, zombie, sole);
		zombie.setPos(at.x, at.y, at.z);
		return zombie;
	}

	/** Под полублоком на накренённом корабле пригнувшийся умещается, а стоящий — нет: ровно как на земле. */
	@GameTest(structure = WIDE, maxTicks = 100)
	public void a_crouching_player_fits_under_a_slab(GameTestHelper test) {
		fill(test, 7, DECK, 7, 13, DECK, 13, Blocks.OAK_PLANKS);
		for (BlockPos pos : BlockPos.betweenClosed(9, DECK + 2, 8, 11, DECK + 2, 12)) {
			test.setBlock(pos, Blocks.OAK_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP));
		}
		fill(test, 9, DECK + 1, 13, 11, DECK + 2, 13, Blocks.OAK_PLANKS);
		ServerConstruct ship = launch(test, 7, DECK, 7);
		ServerPlayer player = guest(test, GameType.SURVIVAL);
		put(player, test.absoluteVec(new Vec3(8, DECK + 1.02, 8)));
		heel(test, ship, new Vec3(0.3, 0.5, -0.3), t -> {
			player.connection.tick();
			if (t == 40) {
				AABB deck = ship.box().move(ship.zero);
				check(test, ship.frame().upright() < 0.94, "корабль не накренился: %.3f", ship.frame().upright());
				for (int i = 0; i < 5; i++) {
					stand(player, ship, new Vec3(deck.minX + 3.5, deck.minY + 1, deck.minZ + 1.5 + i * 0.7));
					check(test, fits(player, Pose.CROUCHING), "место %d: пригнувшийся не помещается", i);
					check(test, fits(player, Pose.SWIMMING), "место %d: ползущий не помещается", i);
					check(test, !fits(player, Pose.STANDING), "место %d: стоящий головой в полублоке", i);
				}
				stand(player, ship, new Vec3(deck.minX + 1, deck.minY + 1, deck.minZ + 3.5));
				check(test, fits(player, Pose.STANDING), "на открытом месте не выпрямиться");
				leave(player);
				test.succeed();
			}
		});
	}

	private static boolean fits(ServerPlayer player, Pose pose) {
		return player.level().noCollision(player, player.getDimensions(pose).makeBoundingBox(player.position()).deflate(1e-7));
	}

	/** На лежащий предмет поставили блок: он выбирается наружу и остаётся на палубе. А сфера опыта на склоне лежит и не дрожит. */
	@GameTest(structure = WIDE, maxTicks = 200)
	public void a_covered_item_gets_out(GameTestHelper test) {
		fill(test, 7, DECK, 7, 13, DECK, 13, Blocks.OAK_PLANKS);
		ServerConstruct ship = launch(test, 7, DECK, 7);
		ItemEntity[] item = {null};
		ExperienceOrb[] orb = {null};
		BlockPos[] cell = {null};
		Vec3[] lies = {null};
		heel(test, ship, new Vec3(0.25, 0.7, 0.2), t -> {
			if (t == 2) {
				cell[0] = inYard(test, ship, 10, DECK + 1, 10);
				item[0] = test.spawnItem(Items.DIAMOND, new Vec3(10.4, DECK + 1.02, 10.5));
				item[0].setDeltaMovement(Vec3.ZERO);
				orb[0] = new ExperienceOrb(test.getLevel(), test.absoluteVec(new Vec3(12.5, DECK + 1.1, 12.5)), Vec3.ZERO, 5);
				orb[0].setDeltaMovement(Vec3.ZERO);
				test.getLevel().addFreshEntity(orb[0]);
			} else if (t == 50) {
				check(test, Ride.host(item[0]) == ship && BlockPos.containing(Figure.sole(ship, item[0]).add(0, 0.1, 0)).equals(cell[0]), "предмет скатился: %s", Figure.sole(ship, item[0]).subtract(Vec3.atLowerCornerOf(cell[0])));
				lies[0] = Figure.sole(ship, orb[0]);
				test.getLevel().setBlockAndUpdate(cell[0], Blocks.STONE.defaultBlockState());
			} else if (t > 50) {
				check(test, Ride.host(orb[0]) == ship, "сфера не на палубе");
				check(test, Figure.sole(ship, orb[0]).distanceTo(lies[0]) < 0.02, "тик %d: сфера сдвинулась на %s", t, Figure.sole(ship, orb[0]).subtract(lies[0]));
			}
			if (t == 90) {
				check(test, Ride.host(item[0]) == ship && Math.abs(height(ship, item[0])) < 1.05, "предмет не на корабле: высота %.2f", height(ship, item[0]));
				check(test, !new AABB(cell[0]).deflate(0.01).intersects(Figure.of(ship, item[0])), "предмет остался в камне: %s", Figure.sole(ship, item[0]).subtract(Vec3.atLowerCornerOf(cell[0])));
				item[0].discard();
				orb[0].discard();
				test.succeed();
			}
		});
	}
}
