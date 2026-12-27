package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.assemble;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.guest;
import static dev.dragonfly.gametest.Shipyard.leave;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.near;
import static dev.dragonfly.gametest.Shipyard.open;
import static dev.dragonfly.gametest.Shipyard.put;

import dev.dragonfly.construct.Flesh;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.entity.Wounds;
import dev.dragonfly.net.BlowPayload;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Конструкции видят тела существ: ложатся на них, едут на них верхом и давят тех, кому не хватает сил. */
public class FleshTest {
	private static final float GRAVITY = 9.81f;

	private static double bottom(GameTestHelper test, ServerConstruct construct) {
		return construct.bounds().minY - test.absoluteVec(Vec3.ZERO).y;
	}

	private static double middle(GameTestHelper test, ServerConstruct construct) {
		return construct.bounds().getCenter().x - test.absoluteVec(Vec3.ZERO).x;
	}

	private static Flesh flesh(GameTestHelper test) {
		return ServerConstructs.of(test.getLevel()).flesh();
	}

	/** Ящик ложится на спину коровы и засыпает, а без неё падает на пол. Полблока высоты — от силы полсердца. */
	@GameTest(maxTicks = 160)
	public void a_box_lies_on_a_cow(GameTestHelper test) {
		Shipyard.floor(test);
		fill(test, 3, 3, 3, 3, 3, 3, Blocks.OAK_PLANKS);
		Cow cow = test.spawnWithNoFreeWill(EntityType.COW, new Vec3(3.5, 1, 3.5));
		ServerConstruct box = assemble(test, 3, 3, 3, 3, 3, 3);
		Vec3 stood = cow.position();
		live(test, box, t -> {
			if (t < 80) {
				check(test, bottom(test, box) > 2.35, "тик %d: ящик прошёл сквозь корову, низ на %.3f", t, bottom(test, box));
			} else if (t == 80) {
				near(test, "низ ящика", 1 + cow.getBbHeight() + Flesh.CROWN, bottom(test, box), 0.02);
				near(test, "вес на корове", -box.mass() * GRAVITY, flesh(test).load(cow).y, box.mass() * 0.1);
				check(test, box.asleep(), "ящик не уснул");
				check(test, cow.position().distanceTo(stood) < 0.05, "корову сдвинуло на %.3f", cow.position().distanceTo(stood));
				check(test, cow.getHealth() >= cow.getMaxHealth() - 1, "корова ранена: %.1f", cow.getHealth());
				cow.discard();
			} else if (t == 130) {
				near(test, "ящик на полу", 1, bottom(test, box), 0.02);
				check(test, !flesh(test).knows(cow), "о корове всё ещё помнят");
				test.succeed();
			}
		});
	}

	/** Корова идёт, и ящик едет на ней. */
	@GameTest(structure = WIDE, maxTicks = 160)
	public void a_walking_cow_carries_a_box(GameTestHelper test) {
		fill(test, 0, 0, 0, 23, 0, 7, Blocks.STONE);
		fill(test, 3, 3, 3, 3, 3, 3, Blocks.OAK_PLANKS);
		Cow cow = test.spawnWithNoFreeWill(EntityType.COW, new Vec3(3.5, 1, 3.5));
		ServerConstruct box = assemble(test, 3, 3, 3, 3, 3, 3);
		live(test, box, t -> {
			if (t > 40) {
				// разгоняется плавно: рывком ящик соскользнул бы
				cow.setDeltaMovement(Math.min((t - 40) * 0.004, 0.08), cow.getDeltaMovement().y, 0);
			}
			if (t == 140) {
				double went = cow.getX() - test.absoluteVec(Vec3.ZERO).x;
				check(test, went > 7, "корова дошла только до %.2f", went);
				near(test, "ящик над коровой", went, middle(test, box), 0.45);
				near(test, "низ ящика", 1 + cow.getBbHeight() + Flesh.CROWN, bottom(test, box), 0.05);
				cow.discard();
				test.succeed();
			}
		});
	}

	/** Упавшее сверху ранит настолько, сколько весит и сколько летело: шерсть едва заденет, доски ушибут, железо раздавит. */
	@GameTest(structure = WIDE, maxTicks = 100)
	public void what_falls_hurts_by_its_weight(GameTestHelper test) {
		open(test);
		fill(test, 0, 0, 0, 23, 0, 7, Blocks.STONE);
		Block[] loads = {Blocks.WHITE_WOOL, Blocks.OAK_PLANKS, Blocks.IRON_BLOCK};
		Cow[] cows = new Cow[3];
		ServerConstruct[] boxes = new ServerConstruct[3];
		for (int i = 0; i < 3; i++) {
			cows[i] = test.spawnWithNoFreeWill(EntityType.COW, new Vec3(3.5 + 8 * i, 1, 3.5));
			fill(test, 3 + 8 * i, 6, 3, 3 + 8 * i, 6, 3, loads[i]);
			boxes[i] = assemble(test, 3 + 8 * i, 6, 3, 3 + 8 * i, 6, 3);
		}
		DamageSource[] source = {null};
		live(test, boxes[0], t -> {
			if (source[0] == null) {
				// игра помнит его только две секунды
				source[0] = cows[1].getLastDamageSource();
			}
			if (t == 60) {
				float[] lost = new float[3];
				for (int i = 0; i < 3; i++) {
					lost[i] = cows[i].getMaxHealth() - cows[i].getHealth();
				}
				// 3,6 блока до спины: по 35 Дж на килограмм груза, а корова весит 122 кг
				check(test, lost[0] <= 1, "шерсть ранила на %.1f", lost[0]);
				check(test, lost[1] >= 4 && lost[1] <= 7, "доски ранили на %.1f", lost[1]);
				check(test, cows[2].isDeadOrDying(), "железо ранило всего на %.1f", lost[2]);
				check(test, source[0].is(DamageTypeTags.DAMAGES_HELMET), "не сверху: %s", source[0]);
				for (Cow cow : cows) {
					cow.discard();
				}
				test.succeed();
			}
		});
	}

	/** Прижатому к скале бежать некуда: медленная плита, которая другого лишь подвинет, его давит. */
	@GameTest(structure = WIDE, maxTicks = 100)
	public void a_slow_wall_crushes_against_a_rock(GameTestHelper test) {
		open(test);
		fill(test, 0, 0, 0, 23, 0, 16, Blocks.STONE);
		fill(test, 10, 1, 2, 11, 3, 4, Blocks.OBSIDIAN);
		Cow[] cows = new Cow[2];
		ServerConstruct[] walls = new ServerConstruct[2];
		for (int i = 0; i < 2; i++) {
			cows[i] = test.spawnWithNoFreeWill(EntityType.COW, new Vec3(9.52, 1, 3.5 + 10 * i));
			fill(test, 5, 1, 2 + 10 * i, 5, 3, 4 + 10 * i, Blocks.IRON_BLOCK);
			walls[i] = assemble(test, 5, 1, 2 + 10 * i, 5, 3, 4 + 10 * i);
		}
		double stood = cows[1].getX();
		live(test, walls[0], t -> {
			for (ServerConstruct wall : walls) {
				Shipyard.steer(test, wall, t > 5 && t < 45 ? new Vec3(2.5, 0, 0) : Vec3.ZERO, Vec3.ZERO);
			}
			if (t == 50) {
				check(test, cows[0].getMaxHealth() - cows[0].getHealth() >= 4, "у скалы осталось %.1f", cows[0].getHealth());
				check(test, cows[1].getHealth() == cows[1].getMaxHealth(), "на просторе осталось %.1f", cows[1].getHealth());
				check(test, cows[1].getX() > stood + 1, "на просторе не подвинуло: %.2f", cows[1].getX() - stood);
				for (Cow cow : cows) {
					cow.discard();
				}
				test.succeed();
			}
		});
	}

	/** Раненого убрали в тот же тик: счёт ему больше не предъявить. */
	@GameTest
	public void the_struck_may_vanish(GameTestHelper test) {
		Cow cow = test.spawnWithNoFreeWill(EntityType.COW, new Vec3(3.5, 1, 3.5));
		Wounds wounds = new Wounds(test.getLevel());
		wounds.add(cow, 0, 1e6, 100, true);
		cow.discard();
		wounds.tick();
		test.succeed();
	}

	/** Игрока ранит то, что видел его клиент: на сервере корабль чуть впереди и задел бы и увернувшегося. */
	@GameTest(structure = WIDE, maxTicks = 100)
	public void a_player_is_hurt_when_his_game_saw_it(GameTestHelper test) {
		open(test);
		fill(test, 0, 0, 0, 23, 0, 7, Blocks.STONE);
		ServerPlayer[] players = new ServerPlayer[2];
		ServerConstruct[] boxes = new ServerConstruct[2];
		for (int i = 0; i < 2; i++) {
			players[i] = guest(test, GameType.SURVIVAL);
			put(players[i], test.absoluteVec(new Vec3(3.5 + 12 * i, 1, 3.5)));
			players[i].setOnGround(true);
			fill(test, 3 + 12 * i, 6, 3, 3 + 12 * i, 6, 3, Blocks.OAK_PLANKS);
			boxes[i] = assemble(test, 3 + 12 * i, 6, 3, 3 + 12 * i, 6, 3);
		}
		int[] told = {0};
		live(test, boxes[0], t -> {
			for (ServerPlayer player : players) {
				player.connection.tick();
			}
			if (told[0] == 0 && flesh(test).load(players[0]).y < 0) {
				check(test, players[0].getHealth() == 20, "ранен раньше, чем сказал его клиент: %.1f", players[0].getHealth());
				told[0] = t;
				ServerConstructs.of(test.getLevel()).walking().struck(players[0], new BlowPayload(boxes[0].id, new Vec3(0, -1, 0), 0.35f, false));
				check(test, players[0].getHealth() < 20, "удара не было");
			}
			if (told[0] > 0 && t == told[0] + 10) {
				// ящик ещё давит: всей его энергии хватило бы на падение с десяти блоков, но часть ушла в пол
				check(test, players[0].getHealth() <= 16 && players[0].getHealth() >= 10, "ранен на %.1f", 20 - players[0].getHealth());
			}
			if (t == 60) {
				check(test, told[0] > 0, "ящик не долетел");
				check(test, players[1].getHealth() == 20, "а увернувшийся ранен: %.1f", players[1].getHealth());
				leave(players[0]);
				leave(players[1]);
				test.succeed();
			}
		});
	}

	/** Восемь тонн курица не удержит. */
	@GameTest(maxTicks = 120)
	public void iron_crushes_a_chicken(GameTestHelper test) {
		Shipyard.floor(test);
		fill(test, 3, 3, 3, 3, 3, 3, Blocks.IRON_BLOCK);
		Chicken chicken = test.spawnWithNoFreeWill(EntityType.CHICKEN, new Vec3(3.5, 1, 3.5));
		ServerConstruct box = assemble(test, 3, 3, 3, 3, 3, 3);
		live(test, box, t -> {
			if (t == 90) {
				near(test, "железо на полу", 1, bottom(test, box), 0.02);
				chicken.discard();
				test.succeed();
			}
		});
	}

	/** Ящик ложится на голову игроку, а присел — опускается за ним. */
	@GameTest(maxTicks = 160)
	public void a_box_lies_on_a_player(GameTestHelper test) {
		Shipyard.floor(test);
		fill(test, 3, 4, 3, 3, 4, 3, Blocks.OAK_PLANKS);
		ServerPlayer steve = guest(test, GameType.SURVIVAL);
		put(steve, test.absoluteVec(new Vec3(3.5, 1, 3.5)));
		steve.setOnGround(true);
		ServerConstruct box = assemble(test, 3, 4, 3, 3, 4, 3);
		live(test, box, t -> {
			steve.connection.tick();
			if (t == 80) {
				near(test, "низ ящика", 1 + steve.getBbHeight() + Flesh.CROWN, bottom(test, box), 0.02);
				check(test, steve.getHealth() == steve.getMaxHealth(), "игрок ранен: %.1f", steve.getHealth());
				leave(steve);
				test.succeed();
			}
		});
	}

	/** Глиняная шапка мнётся под ящиком, пока он не ляжет на камень. */
	@GameTest(maxTicks = 160)
	public void clay_gives_way_and_stone_holds(GameTestHelper test) {
		Shipyard.floor(test);
		fill(test, 3, 3, 3, 3, 3, 3, Blocks.OAK_PLANKS);
		Idol idol = new Idol(test.getLevel(), test.absoluteVec(new Vec3(3.5, 1, 3.5)));
		Vec3 stood = idol.position();
		ServerConstruct box = assemble(test, 3, 3, 3, 3, 3, 3);
		live(test, box, t -> {
			if (t == 100) {
				near(test, "высота шапки", Idol.FLAT, idol.cap, 1e-6);
				near(test, "низ ящика", 1 + Idol.STONE + Idol.FLAT, bottom(test, box), 0.02);
				near(test, "вес на истукане", -box.mass() * GRAVITY, idol.load().y, box.mass() * 0.1);
				check(test, box.asleep(), "ящик не уснул");
				check(test, idol.position().equals(stood), "истукана сдвинуло в %s", idol.position());
				idol.discard();
				test.succeed();
			}
		});
	}

	/** Вкопанного не отодвинет и налетевший ящик: он упирается в тело. */
	@GameTest(maxTicks = 120)
	public void a_rooted_one_stands_its_ground(GameTestHelper test) {
		Shipyard.floor(test);
		fill(test, 1, 1, 3, 1, 1, 3, Blocks.OAK_PLANKS);
		Idol idol = new Idol(test.getLevel(), test.absoluteVec(new Vec3(4.5, 1, 3.5)));
		Vec3 stood = idol.position();
		ServerConstruct box = assemble(test, 1, 1, 3, 1, 1, 3);
		ServerConstructs.of(test.getLevel()).launch(box, new Vec3(8, 0, 0), Vec3.ZERO);
		double[] hardest = {0};
		live(test, box, t -> {
			hardest[0] = Math.max(hardest[0], Math.abs(idol.load().x));
			check(test, idol.position().equals(stood), "тик %d: истукана сдвинуло в %s", t, idol.position());
			check(test, middle(test, box) < 4.5 - 0.4 - 0.5 + 0.05, "тик %d: ящик вошёл в него, середина на %.3f", t, middle(test, box));
			if (t == 60) {
				check(test, hardest[0] > 10_000, "удара не было: не больше %.0f Н", hardest[0]);
				idol.discard();
				test.succeed();
			}
		});
	}

	/** Что лежит на седоке, то весит и для палубы. */
	@GameTest(maxTicks = 160, structure = WIDE)
	public void a_load_on_a_rider_weighs_on_the_deck(GameTestHelper test) {
		open(test);
		fill(test, 0, 0, 0, 23, 0, 11, Blocks.STONE);
		fill(test, 2, 1, 2, 6, 1, 6, Blocks.OAK_PLANKS);
		ServerConstruct deck = assemble(test, 2, 1, 2, 6, 1, 6);
		Cow cow = test.spawnWithNoFreeWill(EntityType.COW, new Vec3(4.5, 2, 4.5));
		ServerConstruct[] box = {null};
		live(test, deck, t -> {
			if (t == 20) {
				fill(test, 4, 4, 4, 4, 4, 4, Blocks.OAK_PLANKS);
				box[0] = assemble(test, 4, 4, 4, 4, 4, 4);
			} else if (t == 110) {
				near(test, "низ ящика", 2 + cow.getBbHeight() + Flesh.CROWN, bottom(test, box[0]), 0.03);
				near(test, "вес на корове", -box[0].mass() * GRAVITY, flesh(test).load(cow).y, box[0].mass() * 0.1);
				check(test, Ride.host(cow) == deck, "корова не на палубе");
				cow.discard();
				test.succeed();
			}
		});
	}
}
