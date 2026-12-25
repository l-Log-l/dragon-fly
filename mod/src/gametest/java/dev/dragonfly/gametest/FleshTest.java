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
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.level.GameType;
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

	/** Ящик ложится на спину коровы и засыпает, а без неё падает на пол. */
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
				check(test, cow.getHealth() == cow.getMaxHealth(), "корова ранена: %.1f", cow.getHealth());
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
