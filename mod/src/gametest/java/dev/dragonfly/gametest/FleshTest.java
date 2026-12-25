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
