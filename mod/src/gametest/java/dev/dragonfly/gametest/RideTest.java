package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.assemble;
import static dev.dragonfly.gametest.Shipyard.born;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.floor;
import static dev.dragonfly.gametest.Shipyard.near;
import static dev.dragonfly.gametest.Shipyard.steer;

import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.entity.Figure;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.yard.Yard;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Существа на конструкциях: сервер, без окна. */
public class RideTest {
	/** Палуба ходит взад и вперёд, кружится и качается, а те, кто на ней, стоят на своих местах и смотрят туда же, куда и она. */
	@GameTest(maxTicks = 200)
	public void riders_keep_their_places(GameTestHelper test) {
		fill(test, 1, 3, 1, 5, 3, 5, Blocks.STONE);
		ServerConstruct deck = assemble(test, 1, 3, 1, 5, 3, 5);
		List<Entity> riders = new ArrayList<>();
		List<Vec3> places = new ArrayList<>();
		float[] yaw = new float[4];
		Frame[] start = {null};
		int[] tick = {0};
		double[] worst = {0, 0, 0};
		test.onEachTick(() -> {
			if (!born(deck)) {
				return;
			}
			int t = ++tick[0];
			double phase = Math.max(t - 40, 0) * 0.1;
			boolean moves = t > 40;
			steer(test, deck, moves ? new Vec3(2 * Math.cos(phase), Math.cos(phase * 2), 0) : Vec3.ZERO, moves ? new Vec3(0.3 * Math.cos(phase), 1, 0) : Vec3.ZERO);
			if (t == 2) {
				riders.add(test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(2.5, 4.1, 2.5)));
				riders.add(test.spawnItem(Items.DIAMOND, new Vec3(4.5, 4.1, 2.5)));
				riders.add(test.spawn(EntityType.OAK_BOAT, new Vec3(2.8, 4.1, 4.4)));
				riders.add(test.spawn(EntityType.ARMOR_STAND, new Vec3(4.5, 4.1, 4.5)));
				riders.get(1).setDeltaMovement(Vec3.ZERO);
			} else if (t == 40) {
				start[0] = deck.frame();
				for (int i = 0; i < riders.size(); i++) {
					Entity rider = riders.get(i);
					check(test, Ride.of(rider) != null && Ride.of(rider).onConstruct(), "%s не стоит на палубе: %s", rider.getName().getString(), rider.position());
					places.add(Figure.sole(deck, rider));
					yaw[i] = rider.getYRot();
				}
			} else if (moves) {
				for (int i = 0; i < riders.size(); i++) {
					Entity rider = riders.get(i);
					Vec3 off = Figure.sole(deck, rider).subtract(places.get(i));
					worst[0] = Math.max(worst[0], Math.hypot(off.x, off.z));
					worst[1] = Math.max(worst[1], Math.abs(off.y));
					worst[2] = Math.max(worst[2], Math.abs(Mth.wrapDegrees(rider.getYRot() - yaw[i] - start[0].yawTo(deck.frame()))));
					check(test, Math.hypot(off.x, off.z) < 0.03 && Math.abs(off.y) < 0.2, "%s на тике %d сместился на %s", rider.getName().getString(), t, off);
					check(test, rider.getDeltaMovement().horizontalDistance() < 0.02, "%s думает, что идёт: %s", rider.getName().getString(), rider.getDeltaMovement());
				}
			}
			if (t == 120) {
				System.out.printf("ПАЛУБА: наибольший сдвиг вдоль %.4f, вверх %.4f, взгляд %.3f°%n", worst[0], worst[1], worst[2]);
				riders.forEach(Entity::discard);
				test.succeed();
			}
		});
	}

	/** Корабль рванул вверх так быстро, как только может: команда едет с ним, а сервер этого не замечает, сколько бы её ни было. */
	@GameTest(maxTicks = 200, structure = Shipyard.WIDE)
	public void the_fastest_ship_is_no_burden(GameTestHelper test) {
		fill(test, 8, 3, 8, 14, 3, 15, Blocks.STONE);
		ServerConstruct deck = assemble(test, 8, 3, 8, 14, 3, 15);
		Shipyard.open(test);
		double start = test.absolutePos(new BlockPos(0, 4, 0)).getY();
		List<Entity> crew = new ArrayList<>();
		double[] height = {start}, best = {Double.MAX_VALUE};
		long[] last = {0};
		Shipyard.live(test, deck, t -> {
			long now = System.nanoTime();
			double top = deck.bounds().maxY;
			steer(test, deck, t > 10 ? new Vec3(0, 800, 0) : Vec3.ZERO, Vec3.ZERO);
			if (t == 2) {
				for (int i = 0; i < 6; i++) {
					crew.add(test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(9 + i, 4.1, 9.5)));
					crew.add(test.spawnItem(Items.DIAMOND, new Vec3(9 + i, 4.1, 13.5)));
				}
			}
			// пока рельеф вокруг не подгружен, корабль ждёт: в счёт идут только тики полёта
			if (top - height[0] > 30) {
				best[0] = Math.min(best[0], (now - last[0]) / 1e6);
			}
			height[0] = top;
			last[0] = now;
			if (top - start > 200) {
				List<String> off = crew.stream().map(one -> "%.2f".formatted(one.getY() - top)).toList();
				System.out.printf("ПАЛУБА: на 800 блоках/с тик %.1f мс%n", best[0]);
				check(test, crew.stream().allMatch(one -> Math.abs(one.getY() - top) < 0.1), "команда отстала от палубы: %s", off);
				check(test, best[0] < 100, "тик на полной скорости — %.0f мс", best[0]);
				crew.forEach(Entity::discard);
				test.succeed();
			}
		});
	}

	/** Вещь летит 30 блоков за тик: корабль её останавливает, где бы на этом пути он ни был. */
	@GameTest(maxTicks = 100, structure = Shipyard.WIDE)
	public void nothing_is_thrown_through_a_ship(GameTestHelper test) {
		fill(test, 2, 3, 8, 8, 3, 15, Blocks.STONE);
		fill(test, 2, 4, 8, 2, 6, 15, Blocks.STONE);
		ServerConstruct ship = assemble(test, 2, 3, 8, 8, 6, 15);
		Shipyard.open(test);
		Entity[] thrown = {null, null};
		Vec3[] zero = {null};
		Shipyard.live(test, ship, t -> {
			steer(test, ship, Vec3.ZERO, Vec3.ZERO);
			if (t == 1) {
				zero[0] = Vec3.atLowerCornerOf(Shipyard.inYard(test, ship, 0, 0, 0));
			} else if (t == 5) {
				thrown[0] = test.spawnItem(Items.DIAMOND, new Vec3(21.5, 5.5, 10.5));
				thrown[0].setDeltaMovement(-30, 0, 0);
				thrown[1] = test.spawnItem(Items.EMERALD, new Vec3(6.5, 48, 13.5));
				thrown[1].setDeltaMovement(0, -30, 0);
			} else if (t == 40) {
				Vec3 side = Figure.sole(ship, thrown[0]).subtract(zero[0]), down = Figure.sole(ship, thrown[1]).subtract(zero[0]);
				check(test, side.distanceTo(new Vec3(3.125, 4, 10.5)) < 0.05, "брошенная в стену не легла под ней: %s", side);
				check(test, down.distanceTo(new Vec3(6.5, 4, 13.5)) < 0.05, "брошенную вниз палуба не остановила: %s", down);
				for (Entity one : thrown) {
					one.discard();
				}
				test.succeed();
			}
		});
	}

	/** Под ногами пропал блок: падает она вместе с кораблём, а не остаётся на месте. */
	@GameTest(maxTicks = 120, structure = Shipyard.WIDE)
	public void a_hole_in_the_deck_keeps_the_speed(GameTestHelper test) {
		fill(test, 0, 3, 1, 6, 3, 7, Blocks.STONE);
		ServerConstruct deck = assemble(test, 0, 3, 1, 6, 3, 7);
		Entity[] pig = {null};
		Vec3[] place = {null};
		int[] tick = {0};
		test.onEachTick(() -> {
			if (!born(deck)) {
				return;
			}
			int t = ++tick[0];
			steer(test, deck, t > 10 ? new Vec3(Math.min((t - 10) * 0.5, 6), 0, 0) : Vec3.ZERO, Vec3.ZERO);
			if (t == 2) {
				pig[0] = test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(3.5, 4.1, 4.5));
			} else if (t == 40) {
				place[0] = Figure.sole(deck, pig[0]);
				BlockPos under = BlockPos.containing(place[0]).below();
				BlockPos.betweenClosed(under.offset(-1, 0, -1), under.offset(1, 0, 1)).forEach(pos -> test.getLevel().removeBlock(pos, false));
			} else if (t > 40) {
				Vec3 off = Figure.sole(deck, pig[0]).subtract(place[0]);
				check(test, off.horizontalDistance() < 0.1, "на тике %d отстала от корабля: %s", t, off);
				if (t == 50) {
					check(test, off.y < -1, "не упала: %s", off);
					pig[0].discard();
					test.succeed();
				}
			}
		});
	}

	/** Подпрыгнул на летящей палубе — приземлился туда же. */
	@GameTest(maxTicks = 120, structure = Shipyard.WIDE)
	public void a_jump_lands_on_the_same_place(GameTestHelper test) {
		fill(test, 0, 3, 1, 4, 3, 5, Blocks.STONE);
		ServerConstruct deck = assemble(test, 0, 3, 1, 4, 3, 5);
		Entity[] pig = {null};
		Vec3[] place = {null};
		int[] tick = {0};
		double[] height = {0};
		test.onEachTick(() -> {
			if (!born(deck)) {
				return;
			}
			int t = ++tick[0];
			steer(test, deck, t > 20 && t < 60 ? new Vec3(2, 0, 0) : Vec3.ZERO, t > 20 && t < 60 ? new Vec3(0, 0.5, 0) : Vec3.ZERO);
			if (t == 2) {
				pig[0] = test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(1.5, 4.1, 3.5));
			} else if (t == 30) {
				place[0] = Figure.sole(deck, pig[0]);
				pig[0].setDeltaMovement(0, 0.42, 0);
			} else if (t > 30) {
				height[0] = Math.max(height[0], Figure.sole(deck, pig[0]).y - place[0].y);
			}
			if (t == 50) {
				Vec3 now = Figure.sole(deck, pig[0]);
				check(test, height[0] > 1, "не подпрыгнула: %.3f", height[0]);
				check(test, Ride.of(pig[0]).onConstruct(), "не приземлилась: %s", now);
				near(test, "вдоль хода", place[0].x, now.x, 0.1);
				near(test, "поперёк хода", place[0].z, now.z, 0.1);
				pig[0].discard();
				test.succeed();
			}
		});
	}

	/** У существа есть вес: балка на опоре лежит ровно, пока на её край не встанет голем. */
	@GameTest(maxTicks = 200)
	public void weight_tips_a_beam(GameTestHelper test) {
		floor(test);
		fill(test, 3, 1, 3, 3, 2, 3, Blocks.STONE);
		fill(test, 0, 3, 3, 6, 3, 3, Blocks.WHITE_WOOL);
		ServerConstruct beam = assemble(test, 0, 3, 3, 6, 3, 3);
		Entity[] golem = {null};
		test.startSequence()
				.thenWaitUntil(() -> check(test, born(beam) && beam.asleep(), "балка не улеглась"))
				.thenExecute(() -> {
					near(test, "лежит ровно", 1, beam.frame().turnOut(new Vec3(1, 0, 0)).x, 1e-3);
					golem[0] = test.spawnWithNoFreeWill(EntityType.IRON_GOLEM, new Vec3(5.8, 4.05, 3.5));
				})
				.thenWaitUntil(() -> {
					double end = beam.frame().turnOut(new Vec3(1, 0, 0)).y;
					check(test, end < -0.2, "край под големом не опустился: %.3f", end);
				})
				.thenExecute(() -> golem[0].discard())
				.thenSucceed();
	}

	/** Что видит игра: место занято, под ногами блок двора, у льда своя скользкость. */
	@GameTest(maxTicks = 100)
	public void the_game_knows_what_is_underfoot(GameTestHelper test) {
		floor(test);
		fill(test, 1, 1, 1, 5, 1, 5, Blocks.STONE);
		fill(test, 3, 1, 1, 5, 1, 5, Blocks.BLUE_ICE);
		ServerConstruct deck = assemble(test, 1, 1, 1, 5, 1, 5);
		Entity[] pigs = {null, null};
		test.startSequence()
				.thenWaitUntil(() -> check(test, born(deck) && deck.asleep(), "палуба не улеглась"))
				.thenExecute(() -> {
					pigs[0] = test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(2, 2.1, 3));
					pigs[1] = test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(4.5, 2.1, 3));
					AABB inside = new AABB(test.absoluteVec(new Vec3(2.2, 1.2, 2.2)), test.absoluteVec(new Vec3(2.8, 1.8, 2.8)));
					check(test, !test.getLevel().noCollision(inside), "место в палубе свободно");
					check(test, test.getLevel().noCollision(inside.move(0, 1.5, 0)), "место над палубой занято");
				})
				.thenExecuteAfter(10, () -> {
					for (Entity pig : pigs) {
						check(test, pig.onGround(), "свинья не на земле");
						BlockPos under = pig.getOnPos();
						check(test, Yard.contains(under) && Constructs.at(test.getLevel(), under) == deck, "под ногами %s", under);
					}
					check(test, test.getLevel().getBlockState(pigs[0].getOnPos()).is(Blocks.STONE), "под первой не камень");
					check(test, test.getLevel().getBlockState(pigs[1].getOnPos()).is(Blocks.BLUE_ICE), "под второй не лёд");
					for (Entity pig : pigs) {
						pig.setDeltaMovement(0, 0, 0.1);
					}
				})
				.thenExecuteAfter(5, () -> {
					double stone = pigs[0].getDeltaMovement().horizontalDistance(), ice = pigs[1].getDeltaMovement().horizontalDistance();
					check(test, ice > 5 * stone, "на льду %.4f, на камне %.4f", ice, stone);
					pigs[0].discard();
					pigs[1].discard();
				})
				.thenSucceed();
	}
}
