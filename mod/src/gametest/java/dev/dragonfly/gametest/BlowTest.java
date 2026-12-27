package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.assemble;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.guest;
import static dev.dragonfly.gametest.Shipyard.launch;
import static dev.dragonfly.gametest.Shipyard.leave;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.near;
import static dev.dragonfly.gametest.Shipyard.open;
import static dev.dragonfly.gametest.Shipyard.put;
import static dev.dragonfly.gametest.Shipyard.steer;

import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Figure;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.net.BlowPayload;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Удары по существам: стена на ходу, падение вместе с палубой, рывок, посадка на поднимающуюся палубу. */
public class BlowTest {
	/** Здоровья хватит на любой из этих ударов. */
	private static final float HEALTH = 200;

	/** Столько здоровья отнимает у существа падение с такой скоростью, блоков/с. */
	private static int harm(double speed) {
		return Math.max(Mth.floor(speed * speed / 64 - 3), 0);
	}

	/** А столько — стена, которая ударила в него с такой скоростью: трёх прощённых блоков у неё нет. */
	private static int strike(double speed) {
		return Mth.floor(speed * speed / 64);
	}

	private static Pig pig(GameTestHelper test, double x, double y, double z) {
		Pig pig = test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(x, y, z));
		pig.getAttribute(Attributes.MAX_HEALTH).setBaseValue(HEALTH);
		pig.setHealth(HEALTH);
		return pig;
	}

	private static float lost(LivingEntity creature) {
		return HEALTH - creature.getHealth();
	}

	/** Плита идёт на свинью; {@code speed} — блоков/с. */
	private static void ram(GameTestHelper test, double speed) {
		open(test);
		fill(test, 0, 0, 0, 7, 0, 7, Blocks.OBSIDIAN);
		fill(test, 0, 1, 2, 0, 3, 4, Blocks.OBSIDIAN);
		ServerConstruct wall = assemble(test, 0, 1, 2, 0, 3, 4);
		Pig pig = pig(test, 3.5, 1, 3.5);
		double[] from = {0};
		int[] hit = {0}, expected = {0};
		boolean flies = speed > 3;
		live(test, wall, t -> {
			if (t < 5) {
				steer(test, wall, Vec3.ZERO, Vec3.ZERO);
				from[0] = pig.getX();
				return;
			}
			if (hit[0] == 0) {
				steer(test, wall, new Vec3(speed, 0, 0), Vec3.ZERO);
				if (pig.getX() - from[0] < 1e-6) {
					check(test, t < 60, "стена не дошла до свиньи");
					return;
				}
				hit[0] = t;
				// пол её чуть притормозил
				double real = wall.speed(pig.position()).x * 20;
				near(test, "скорость стены", speed, real, 0.5);
				expected[0] = strike(real);
			} else {
				steer(test, wall, Vec3.ZERO, Vec3.ZERO);
			}
			if (t == hit[0] + 1) {
				check(test, lost(pig) == expected[0], "скорость %.0f: свинья потеряла %.1f, а должна %d", speed, lost(pig), expected[0]);
				check(test, pig.onGround() != flies, "скорость %.0f: %s", speed, flies ? "свинью не подбросило" : "свинью подбросило");
			} else if (t == hit[0] + 3) {
				double before = from[0];
				from[0] = pig.getX();
				if (flies) {
					near(test, "скорость полёта", speed, (from[0] - pig.xo) * 20 + Ride.of(pig).drift().x * 20, 0.1 * speed);
				} else {
					check(test, pig.getX() > before && pig.getX() - before < 0.6, "медленная стена отбросила на %.2f", pig.getX() - before);
				}
				pig.discard();
				test.succeed();
			}
		});
	}

	/** Медленная стена толкает и не ранит. */
	@GameTest(maxTicks = 80)
	public void a_slow_wall_pushes(GameTestHelper test) {
		ram(test, 2);
	}

	/** Быстрая бьёт и уносит перед собой. */
	@GameTest(maxTicks = 80, structure = WIDE)
	public void a_fast_wall_strikes(GameTestHelper test) {
		ram(test, 20);
	}

	@GameTest(maxTicks = 80, structure = WIDE)
	public void a_faster_wall_strikes_harder(GameTestHelper test) {
		ram(test, 42);
	}

	/** Лодку такая стена разбивает, и та тут же всех высаживает. Седоку от этого не легче: в ударе он был вместе с ней. */
	@GameTest(maxTicks = 80, structure = WIDE)
	public void a_wrecked_boat_does_not_save_its_passenger(GameTestHelper test) {
		open(test);
		fill(test, 0, 0, 0, 23, 0, 7, Blocks.OBSIDIAN);
		fill(test, 0, 1, 2, 0, 3, 4, Blocks.OBSIDIAN);
		ServerConstruct wall = assemble(test, 0, 1, 2, 0, 3, 4);
		Entity boat = test.spawn(EntityType.OAK_BOAT, new Vec3(7, 1, 3.5));
		Pig pig = pig(test, 7, 1, 3.5);
		check(test, pig.startRiding(boat, true, false), "свинья не села в лодку");
		int[] wrecked = {0};
		live(test, wall, t -> {
			steer(test, wall, t < 5 ? Vec3.ZERO : new Vec3(25, 0, 0), Vec3.ZERO);
			check(test, wrecked[0] > 0 || t < 40, "лодка цела");
			if (boat.isRemoved() && ++wrecked[0] == 4) {
				check(test, Math.abs(lost(pig) - strike(25)) <= 1, "свинья потеряла %.1f, а должна около %d", lost(pig), strike(25));
				check(test, pig.getX() > wall.bounds().maxX, "свинья на %.2f, а стена уже на %.2f", pig.getX(), wall.bounds().maxX);
				near(test, "скорость полёта", 25, (pig.getX() - pig.xo) * 20 + Ride.of(pig).drift().x * 20, 2.5);
				pig.discard();
				test.succeed();
			}
		});
	}

	/** Так летит ящик из шерсти, блоков/с: до следующей единицы урона далеко, и ноги свиньи, которыми она упирается, счёта не меняют. */
	private static final double FLIES = 21;

	/** Лёгкий ящик сам отлетает от тяжёлой свиньи: скорость делится между ними, как у двух шаров из глины, а с нею и боль. */
	@GameTest(maxTicks = 80, structure = WIDE)
	public void a_light_wall_gives_way(GameTestHelper test) {
		open(test);
		fill(test, 0, 0, 0, 7, 0, 7, Blocks.OBSIDIAN);
		test.setBlock(1, 1, 3, Blocks.WHITE_WOOL);
		ServerConstruct crate = assemble(test, 1, 1, 3, 1, 1, 3);
		// ящик пролетает за тик блок с лишним и должен дойти до неё посреди тика, а не на его границе
		Pig pig = pig(test, 5, 1, 3.5);
		double[] speed = {0, 0};
		int[] hit = {0};
		live(test, crate, t -> {
			if (t < 5) {
				speed[0] = pig.getX();
				return;
			}
			// ударившийся ящик теряет скорость сразу, а свинья сдвинется только своим ходом: разгонять его заново уже нельзя
			if (hit[0] == 0 && pig.getX() == speed[0] && (t < 7 || crate.velocity().x > FLIES - 1)) {
				steer(test, crate, new Vec3(FLIES, 0, 0), Vec3.ZERO);
				check(test, t < 40, "ящик не долетел");
				return;
			}
			hit[0]++;
			if (hit[0] == 2) {
				// отдачу он получает со следующим шагом
				double pigs = Ride.of(pig).drift().x * 20, crates = crate.velocity().x, weight = 0.9 * 0.9 * 0.9 * 108;
				near(test, "потеряла", Mth.floor(FLIES * FLIES / 64 / (1 + weight / crate.mass())), lost(pig), 0);
				near(test, "масса ящика", 130, crate.mass(), 1e-3);
				near(test, "скорость свиньи", FLIES / (1 + weight / crate.mass()), pigs, 0.5);
				near(test, "скорость ящика", pigs, crates, 1.5);
				pig.discard();
				test.succeed();
			}
		});
	}

	/** Палуба падает и бьётся о землю: для стоящего это падение на блок под ним. На сене мягко, на обсидиане больно. */
	@GameTest(maxTicks = 100)
	public void falling_with_the_deck_is_a_fall(GameTestHelper test) {
		open(test);
		fill(test, 0, 0, 0, 7, 0, 7, Blocks.OBSIDIAN);
		fill(test, 1, 16, 1, 5, 16, 5, Blocks.OBSIDIAN);
		fill(test, 1, 16, 1, 2, 16, 5, Blocks.HAY_BLOCK);
		ServerConstruct deck = assemble(test, 1, 16, 1, 5, 16, 5);
		Pig[] pigs = {null, null};
		double floor = test.absoluteVec(Vec3.ZERO).y + 1;
		int[] fell = {0};
		live(test, deck, t -> {
			if (t == 2) {
				pigs[0] = pig(test, 4.5, 17, 3.5);
				pigs[1] = pig(test, 2, 17, 3.5);
			}
			double speed = Math.clamp((t - 10) * 2, 0, 20);
			if (fell[0] == 0 && deck.bounds().minY - floor > 1.1) {
				steer(test, deck, new Vec3(0, -speed, 0), Vec3.ZERO);
				if (t > 10) {
					check(test, lost(pigs[0]) == 0 && Ride.of(pigs[0]).onConstruct(), "тик %d: свинья не на палубе или уже ранена", t);
				}
			} else if (++fell[0] == 5) {
				check(test, lost(pigs[0]) == harm(20.5), "на обсидиане потеряла %.1f, а должна %d", lost(pigs[0]), harm(20.5));
				check(test, lost(pigs[1]) == 0, "на сене потеряла %.1f", lost(pigs[1]));
				pigs[0].discard();
				pigs[1].discard();
				test.succeed();
			}
		});
	}

	/** Плавное торможение ноги гасят, а при ударе о скалу стоящий летит дальше сам. */
	@GameTest(maxTicks = 100, structure = WIDE)
	public void a_jolt_throws_who_stands(GameTestHelper test) {
		open(test);
		fill(test, 0, 3, 0, 6, 3, 6, Blocks.STONE);
		ServerConstruct deck = assemble(test, 0, 3, 0, 6, 3, 6);
		Pig[] pig = {null};
		Vec3[] place = {null};
		live(test, deck, t -> {
			// разгон и плавная остановка, потом разгон обратно и остановка рывком
			double speed = t < 20 ? Math.max(t - 10, 0) * 2 : t < 28 ? 18 - (t - 19) * 2 : t < 30 ? 0 : t < 40 ? (30 - t) * 2 : 0;
			steer(test, deck, new Vec3(speed, 0, 0), Vec3.ZERO);
			if (t == 2) {
				pig[0] = pig(test, 3.5, 4, 3.5);
			} else if (t == 9) {
				place[0] = Figure.sole(deck, pig[0]);
			} else if (t > 9 && t <= 40) {
				Vec3 now = Figure.sole(deck, pig[0]);
				check(test, Ride.of(pig[0]).onConstruct() && now.distanceTo(place[0]) < 0.05, "тик %d: плавный ход сдвинул свинью на %s", t, now.subtract(place[0]));
			} else if (t == 43) {
				check(test, Ride.of(pig[0]).host() == 0 && !pig[0].onGround(), "рывок не сорвал свинью с палубы");
				near(test, "скорость полёта", -18, Ride.of(pig[0]).drift().x * 20, 1.5);
				check(test, lost(pig[0]) == 0, "рывок вдоль палубы ранил на %.1f", lost(pig[0]));
				pig[0].discard();
				test.succeed();
			}
		});
	}

	/** Корабль на несколько тиков замер: мир впереди ещё не загружен. Это не удар о стену: ни стоящий, ни подпрыгнувший с места не сойдёт. */
	@GameTest(maxTicks = 100, structure = WIDE)
	public void a_ship_that_waits_for_the_world_throws_nobody(GameTestHelper test) {
		open(test);
		fill(test, 0, 3, 0, 6, 3, 6, Blocks.STONE);
		ServerConstruct deck = assemble(test, 0, 3, 0, 6, 3, 6);
		Pig[] pigs = new Pig[2];
		Vec3[] places = new Vec3[2];
		live(test, deck, t -> {
			// за проверку она проходит 14 блоков и до соседней клетки не долетает
			steer(test, deck, new Vec3(Math.clamp(t - 10, 0, 10), 0, 0), Vec3.ZERO);
			if (t == 2) {
				pigs[0] = pig(test, 2.5, 4, 2.5);
				pigs[1] = pig(test, 4.5, 4, 4.5);
			} else if (t == 23) {
				for (int i = 0; i < 2; i++) {
					places[i] = Figure.sole(deck, pigs[i]);
				}
				pigs[1].setDeltaMovement(0, 0.42, 0);
			} else if (t == 26 || t == 30) {
				check(test, t == 30 || !pigs[1].onGround(), "свинья не подпрыгнула");
				ServerConstructs.of(test.getLevel()).orders().hold(deck.id, true);
			} else if (t == 27 || t == 33) {
				ServerConstructs.of(test.getLevel()).orders().hold(deck.id, false);
			} else if (t == 45) {
				for (int i = 0; i < 2; i++) {
					double slid = Figure.sole(deck, pigs[i]).distanceTo(places[i]);
					check(test, Ride.of(pigs[i]).onConstruct() && slid < 0.05, "%s сошла с места на %.2f", i == 0 ? "стоявшая" : "прыгнувшая", slid);
					pigs[i].discard();
				}
				test.succeed();
			}
		});
	}

	/** Свинья падает на палубу, которая сама идёт вверх или вниз. */
	private static void meet(GameTestHelper test, int height, double drop, double speed) {
		open(test);
		fill(test, 1, height, 1, 5, height, 5, Blocks.OBSIDIAN);
		ServerConstruct deck = assemble(test, 1, height, 1, 5, height, 5);
		Pig[] pig = {null};
		double[] top = {0};
		live(test, deck, t -> {
			steer(test, deck, new Vec3(0, speed, 0), Vec3.ZERO);
			if (t == 2) {
				pig[0] = pig(test, 3.5, height + 1 + drop, 3.5);
				top[0] = pig[0].getY();
			} else if (t > 2 && pig[0].onGround()) {
				double falls = Math.sqrt(64 * (top[0] - pig[0].getY())), closing = falls + speed;
				check(test, Math.abs(lost(pig[0]) - harm(closing)) <= 1, "палуба %.0f: потеряла %.1f, а ударило на %.1f блока/с, то есть на %d", speed, lost(pig[0]), closing, harm(closing));
				check(test, Math.signum(speed) * (harm(closing) - harm(falls)) > 2, "палуба %.0f: разницы с неподвижной не видно", speed);
				pig[0].discard();
				test.succeed();
			}
		});
	}

	@GameTest(maxTicks = 80)
	public void a_rising_deck_hits_harder(GameTestHelper test) {
		meet(test, 1, 9, 10);
	}

	@GameTest(maxTicks = 80)
	public void a_sinking_deck_hits_softer(GameTestHelper test) {
		meet(test, 24, 5, -10);
	}

	/** Об ударе по игроку говорит его клиент. Сервер верит ему ровно настолько, насколько такой удар возможен. */
	@GameTest(maxTicks = 120, structure = WIDE)
	public void a_player_tells_of_the_blow(GameTestHelper test) {
		open(test);
		fill(test, 0, 0, 0, 7, 0, 7, Blocks.OBSIDIAN);
		fill(test, 1, 2, 2, 1, 4, 4, Blocks.OBSIDIAN);
		ServerConstruct wall = assemble(test, 1, 2, 2, 1, 4, 4);
		ServerPlayer player = guest(test, GameType.SURVIVAL);
		ServerConstructs constructs = ServerConstructs.of(test.getLevel());
		Vec3 normal = new Vec3(1, 0, 0);
		live(test, wall, t -> {
			steer(test, wall, t >= 80 && t < 84 ? new Vec3(20, 0, 0) : Vec3.ZERO, Vec3.ZERO);
			if (t == 2) {
				put(player, test.absoluteVec(new Vec3(6.5, 1, 3.5)));
			} else if (t == 75) {
				// корабль стоит: удариться о него так сильно нельзя
				constructs.walking().struck(player, new BlowPayload(wall.id, normal, 5, false));
				check(test, player.getHealth() == 20, "стоящий корабль ранил на %.1f", 20 - player.getHealth());
			} else if (t == 82) {
				constructs.walking().struck(player, new BlowPayload(wall.id, normal, 1, false));
				constructs.walking().struck(player, new BlowPayload(wall.id, normal, 5, false));
				check(test, player.getHealth() == 20 - strike(20), "удар на 20 блоков/с ранил на %.1f", 20 - player.getHealth());
			} else if (t == 100) {
				constructs.walking().struck(player, new BlowPayload(wall.id, normal, 50, false));
				check(test, player.getHealth() >= 20 - strike(20) - strike(23), "сервер поверил в невозможный удар: осталось %.1f", player.getHealth());
				check(test, player.getHealth() < 20 - strike(20), "поздний пакет пропал");
				leave(player);
				test.succeed();
			}
		});
	}

	/** Клиент игрока отвечает не сразу, и корабль уходит за это время на пять блоков. Удар всё равно один, каким бы толстым ни был корпус. */
	@GameTest(maxTicks = 80, structure = WIDE)
	public void a_thick_hull_strikes_once(GameTestHelper test) {
		open(test);
		fill(test, 0, 0, 0, 23, 0, 7, Blocks.OBSIDIAN);
		fill(test, 0, 2, 2, 5, 4, 4, Blocks.OBSIDIAN);
		ServerConstruct hull = assemble(test, 0, 2, 2, 5, 4, 4);
		ServerPlayer player = guest(test, GameType.SURVIVAL);
		put(player, test.absoluteVec(new Vec3(14.5, 1, 3.5)));
		player.setOnGround(true);
		ServerConstructs constructs = ServerConstructs.of(test.getLevel());
		int[] hit = {0};
		live(test, hull, t -> {
			player.connection.tick();
			steer(test, hull, t < 5 ? Vec3.ZERO : new Vec3(20, 0, 0), Vec3.ZERO);
			if (hit[0] == 0 && constructs.flesh().struckBy(player) == hull) {
				hit[0] = t;
			}
			check(test, t < 40 || hit[0] > 0, "корабль не долетел");
			if (hit[0] > 0 && t == hit[0] + 5) {
				check(test, player.getHealth() == 20, "ранен раньше, чем сказал его клиент: %.1f", player.getHealth());
				constructs.walking().struck(player, new BlowPayload(hull.id, new Vec3(1, 0, 0), 1, false));
			} else if (hit[0] > 0 && t == hit[0] + 8) {
				check(test, player.getHealth() == 20 - strike(20), "потерял %.1f, а должен %d", 20 - player.getHealth(), strike(20));
				leave(player);
				test.succeed();
			}
		});
	}

	/** Лёгкий плот сбивает игрока, чей клиент молчит, и скорость теряет один раз: столько, сколько отдал ему. */
	@GameTest(maxTicks = 80, structure = WIDE)
	public void a_silent_player_slows_a_raft_once(GameTestHelper test) {
		open(test);
		fill(test, 0, 0, 0, 23, 0, 7, Blocks.OBSIDIAN);
		fill(test, 1, 2, 3, 6, 3, 3, Blocks.WHITE_WOOL);
		ServerConstruct raft = assemble(test, 1, 2, 3, 6, 3, 3);
		ServerPlayer player = guest(test, GameType.SURVIVAL);
		put(player, test.absoluteVec(new Vec3(12.5, 1, 3.5)));
		player.setOnGround(true);
		ServerConstructs constructs = ServerConstructs.of(test.getLevel());
		int[] hit = {0};
		live(test, raft, t -> {
			player.connection.tick();
			if (hit[0] == 0 && constructs.flesh().struckBy(player) == raft) {
				hit[0] = t;
			}
			if (hit[0] == 0) {
				steer(test, raft, t < 5 ? Vec3.ZERO : new Vec3(10, 0, 0), Vec3.ZERO);
				check(test, t < 40, "плот не долетел");
			} else if (t == hit[0] + 7) {
				near(test, "скорость плота", 10 * raft.mass() / (raft.mass() + 70), raft.velocity().x, 0.15);
				check(test, player.getHealth() == 20, "ранен на %.1f, а его клиент удара не видел", 20 - player.getHealth());
				check(test, !player.isVisuallyCrawling(), "лёг и ползёт");
				leave(player);
				test.succeed();
			}
		});
	}

	/** Под этим кораблём можно только проползти, а этот стоит на самом полу. */
	@GameTest(maxTicks = 100, structure = WIDE)
	public void a_runner_ahead_of_a_hovering_ship_stays_upright(GameTestHelper test) {
		chased(test, 2);
	}

	@GameTest(maxTicks = 100, structure = WIDE)
	public void a_runner_ahead_of_a_ship_breathes(GameTestHelper test) {
		chased(test, 1);
	}

	/**
	 * Игрок бежит прямо перед кораблём, каким видел его пять тиков назад, а на сервере корабль уже на нём. Он не ранен и не ползёт. Потом
	 * корабль встал, а игрок так под ним и остался — тогда всё по-настоящему.
	 */
	private static void chased(GameTestHelper test, int bottom) {
		open(test);
		fill(test, 0, 0, 0, 23, 0, 7, Blocks.OBSIDIAN);
		fill(test, 0, bottom, 2, 7, bottom + 2, 4, Blocks.SPRUCE_PLANKS);
		ServerConstruct ship = assemble(test, 0, bottom, 2, 7, bottom + 2, 4);
		ServerPlayer player = guest(test, GameType.SURVIVAL);
		put(player, test.absoluteVec(new Vec3(9.5, 1, 3.5)));
		player.setOnGround(true);
		List<Double> fronts = new ArrayList<>();
		float[] least = {20};
		live(test, ship, t -> {
			boolean runs = t < 45;
			steer(test, ship, t < 5 || !runs ? Vec3.ZERO : new Vec3(6, 0, 0), Vec3.ZERO);
			fronts.add(ship.bounds().maxX);
			player.connection.tick();
			if (runs) {
				double ahead = fronts.get(Math.max(fronts.size() - 6, 0)) + 0.4;
				player.connection.handleMovePlayer(new ServerboundMovePlayerPacket.Pos(Math.max(ahead, player.getX()), player.getY(), player.getZ(), true, false));
				check(test, player.getHealth() == 20, "на бегу ранен: %s", player.getLastDamageSource());
				check(test, !player.isVisuallyCrawling(), "на бегу лёг и ползёт");
				check(test, t < 44 || player.getX() < ship.bounds().maxX - 0.7, "на сервере корабль его и не накрывал");
			}
			least[0] = Math.min(least[0], player.getHealth());
			if (t == 80) {
				check(test, bottom == 1 ? least[0] < 20 : player.isVisuallyCrawling(), "корабль встал прямо на нём, а он как ни в чём не бывало");
				leave(player);
				test.succeed();
			}
		});
	}

	/** Прижатому к скале лететь некуда: медленная плита его давит, и давит столько, сколько насчитал движок. */
	@GameTest(maxTicks = 100, structure = WIDE)
	public void a_player_is_crushed_against_a_rock(GameTestHelper test) {
		open(test);
		fill(test, 0, 0, 0, 23, 0, 7, Blocks.STONE);
		fill(test, 10, 1, 2, 11, 3, 4, Blocks.OBSIDIAN);
		fill(test, 5, 1, 2, 5, 3, 4, Blocks.IRON_BLOCK);
		ServerConstruct slab = assemble(test, 5, 1, 2, 5, 3, 4);
		ServerPlayer player = guest(test, GameType.SURVIVAL);
		put(player, test.absoluteVec(new Vec3(9.69, 1, 3.5)));
		player.setOnGround(true);
		ServerConstructs constructs = ServerConstructs.of(test.getLevel());
		int[] hit = {0};
		live(test, slab, t -> {
			player.connection.tick();
			steer(test, slab, t < 5 ? Vec3.ZERO : new Vec3(2.5, 0, 0), Vec3.ZERO);
			if (hit[0] == 0 && constructs.flesh().load(player).x > 0) {
				hit[0] = t;
				constructs.walking().struck(player, new BlowPayload(slab.id, new Vec3(1, 0, 0), 0.125f, false));
			}
			check(test, t < 60 || hit[0] > 0, "плита не доехала");
			if (hit[0] > 0 && t == hit[0] + 10) {
				check(test, player.getHealth() <= 16, "у скалы осталось %.1f", player.getHealth());
				leave(player);
				test.succeed();
			}
		});
	}

	/** Корабль ложится на свинью: она либо выбирается, либо задыхается под ним, как под песком. */
	@GameTest(maxTicks = 160)
	public void a_ship_lies_down_on_a_pig(GameTestHelper test) {
		open(test);
		fill(test, 0, 0, 0, 7, 0, 7, Blocks.OBSIDIAN);
		fill(test, 1, 3, 1, 5, 5, 5, Blocks.STONE);
		ServerConstruct ship = assemble(test, 1, 3, 1, 5, 5, 5);
		Pig pig = pig(test, 3.5, 1, 3.5);
		live(test, ship, t -> {
			if (t < 60) {
				steer(test, ship, new Vec3(0, -2, 0), Vec3.ZERO);
			} else if (t == 120) {
				boolean inside = ship.box().contains(ship.frame().in(pig.getX(), pig.getEyeY(), pig.getZ()));
				check(test, !inside || lost(pig) > 0, "свинья живёт внутри камня");
				pig.discard();
				test.succeed();
			}
		});
	}

	/** Что взрыв сделал со скоростью и вращением корабля за два тика. */
	private interface Blasted {
		void check(ServerConstruct ship, Vec3 pushed, Vec3 spun);
	}

	/** Взрыв без поломок в этом месте от середины корабля; корабль висит неподвижно. */
	private static void blast(GameTestHelper test, ServerConstruct ship, Vec3 aside, float radius, Blasted blasted) {
		live(test, ship, t -> {
			if (t < 10) {
				steer(test, ship, Vec3.ZERO, Vec3.ZERO);
			} else if (t == 10) {
				Vec3 at = ship.toWorld(ship.box().getCenter().add(Vec3.atLowerCornerOf(ship.zero)).add(aside));
				test.getLevel().explode(null, at.x, at.y, at.z, radius, Level.ExplosionInteraction.NONE);
			} else if (t == 11) {
				// тяготение: полтика до взрыва и целый после
				blasted.check(ship, ship.velocity().add(0, 9.81 * 0.05 * 1.5, 0), ship.spin());
				test.succeed();
			}
		});
	}

	/** Плот 7×7 подбросит взрывом под ним ровно так, как считается по закону: давление спадает к двум радиусам и давит на всё днище. */
	@GameTest(maxTicks = 60, structure = WIDE)
	public void a_blast_lifts_a_raft(GameTestHelper test) {
		fill(test, 8, 5, 8, 14, 5, 14, Blocks.OAK_PLANKS);
		ServerConstruct ship = launch(test, 8, 5, 8);
		double expected = 0;
		for (double x = -3.45; x < 3.5; x += 0.1) {
			for (double z = -3.45; z < 3.5; z += 0.1) {
				expected += 1296 * Math.max(1 - Math.sqrt(x * x + z * z + 1.5 * 1.5) / 8, 0) * 0.01;
			}
		}
		double impulse = expected;
		blast(test, ship, new Vec3(0, -2, 0), 4, (raft, pushed, spun) -> {
			near(test, "скорость плота", impulse / raft.mass(), pushed.y, 0.03 * impulse / raft.mass());
			check(test, pushed.y > 0.5 && Math.abs(pushed.x) + Math.abs(pushed.z) < 0.01 && spun.length() < 0.01, "плот унесло вбок: %s, вращение %s", pushed, spun);
		});
	}

	/** Взрыв под носом задирает нос, а лежащий на палубе — давит её вниз. */
	@GameTest(maxTicks = 60, structure = WIDE)
	public void a_blast_under_the_bow_lifts_it(GameTestHelper test) {
		fill(test, 6, 5, 10, 17, 5, 12, Blocks.OAK_PLANKS);
		blast(test, launch(test, 6, 5, 10), new Vec3(6, -1, 0), 3, (raft, pushed, spun) -> {
			check(test, pushed.y > 0.2 && spun.z > 0.05 && Math.abs(spun.x) + Math.abs(spun.y) < 0.01, "нос не поднялся: скорость %s, вращение %s", pushed, spun);
		});
	}

	@GameTest(maxTicks = 60, structure = WIDE)
	public void a_blast_on_the_deck_presses_it_down(GameTestHelper test) {
		fill(test, 8, 5, 8, 14, 5, 14, Blocks.OAK_PLANKS);
		blast(test, launch(test, 8, 5, 8), new Vec3(0, 0.56, 0), 4, (raft, pushed, spun) -> {
			check(test, pushed.y < -1 && spun.length() < 0.02, "взрыв на палубе: скорость %s, вращение %s", pushed, spun);
		});
	}

	/** За стеной мира тихо. */
	@GameTest(maxTicks = 60, structure = WIDE)
	public void a_wall_shades_a_blast(GameTestHelper test) {
		fill(test, 8, 5, 8, 14, 5, 14, Blocks.OAK_PLANKS);
		fill(test, 0, 3, 0, 22, 3, 22, Blocks.OBSIDIAN);
		blast(test, launch(test, 8, 5, 8), new Vec3(0, -3, 0), 4, (raft, pushed, spun) -> {
			check(test, pushed.length() < 0.01, "сквозь стену плот толкнуло на %s", pushed);
		});
	}

	/** Взрыв в закрытой каюте корабль не сдвинет, где бы в ней ни рвануло: иначе он летал бы на собственных взрывах. Открыли крышу — тянет. */
	@GameTest(maxTicks = 60, structure = WIDE)
	public void a_blast_in_a_closed_cabin_moves_nothing(GameTestHelper test) {
		fill(test, 8, 1, 8, 14, 6, 14, Blocks.OAK_PLANKS);
		fill(test, 9, 2, 9, 13, 5, 13, Blocks.AIR);
		blast(test, launch(test, 8, 1, 8), new Vec3(1.5, 0, 1), 4, (raft, pushed, spun) -> {
			// две тысячных — это выталкивает воздух
			check(test, pushed.length() < 0.004 && spun.length() < 0.001, "закрытую каюту толкнуло на %s, вращение %s", pushed, spun);
		});
	}

	@GameTest(maxTicks = 60, structure = WIDE)
	public void a_blast_in_an_open_barrel_drives_it(GameTestHelper test) {
		fill(test, 8, 1, 8, 14, 6, 14, Blocks.OAK_PLANKS);
		fill(test, 9, 2, 9, 13, 6, 13, Blocks.AIR);
		blast(test, launch(test, 8, 1, 8), new Vec3(0, 0, 0), 4, (raft, pushed, spun) -> {
			check(test, pushed.y < -0.03 && Math.abs(pushed.x) + Math.abs(pushed.z) < 0.01, "бочку без крышки толкнуло на %s", pushed);
		});
	}
}
