package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.assemble;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.column;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.floor;
import static dev.dragonfly.gametest.Shipyard.guest;
import static dev.dragonfly.gametest.Shipyard.inYard;
import static dev.dragonfly.gametest.Shipyard.leave;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.near;
import static dev.dragonfly.gametest.Shipyard.put;
import static dev.dragonfly.gametest.Shipyard.steer;
import static dev.dragonfly.gametest.Shipyard.voyage;

import dev.dragonfly.api.Construct;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.entity.Attached;
import dev.dragonfly.yard.Yard;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity;
import net.minecraft.world.entity.decoration.painting.Painting;
import net.minecraft.world.entity.decoration.painting.PaintingVariants;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

/** То, что висит на блоках конструкций: рамки, картины, поводки. */
public class AttachedTest {
	private static <T extends Entity> List<T> yard(ServerConstruct deck, Class<T> type) {
		return Attached.within(deck.level(), deck.box().inflate(1).move(deck.zero)).stream().filter(type::isInstance).map(type::cast).toList();
	}

	/** Рамка и картина переезжают вместе со стеной и живут дальше: рамку видно, её поворачивает рука, предмет из неё выбивает стрела. */
	@GameTest(maxTicks = 220)
	public void a_frame_sails_with_its_wall(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 1, 3, 1, 5, 3, 5, Blocks.OAK_PLANKS);
		fill(test, 1, 4, 1, 5, 5, 1, Blocks.OAK_PLANKS);
		ItemFrame hung = new ItemFrame(level, test.absolutePos(new BlockPos(1, 4, 2)), Direction.SOUTH);
		hung.setItem(new ItemStack(Items.DIAMOND));
		level.addFreshEntity(hung);
		Painting picture = new Painting(level, test.absolutePos(new BlockPos(4, 4, 2)), Direction.SOUTH, level.registryAccess().lookupOrThrow(Registries.PAINTING_VARIANT).getOrThrow(PaintingVariants.MATCH));
		check(test, picture.survives(), "картина не держится и на обычной стене");
		level.addFreshEntity(picture);
		AABB canvas = picture.getBoundingBox();
		ServerConstruct deck = assemble(test, 1, 3, 1, 5, 5, 5);
		ServerPlayer[] player = {null};
		ItemFrame[] frame = {null};
		Painting[] painting = {null};
		Arrow[] arrow = {null};
		voyage(test, deck, t -> {
			if (t == 1) {
				check(test, level.getEntitiesOfClass(HangingEntity.class, deck.bounds().inflate(1)).isEmpty(), "на прежнем месте что-то висит");
				check(test, yard(deck, ItemFrame.class).size() == 1 && yard(deck, Painting.class).size() == 1, "во дворе рамок %d, картин %d", yard(deck, ItemFrame.class).size(), yard(deck, Painting.class).size());
				frame[0] = yard(deck, ItemFrame.class).getFirst();
				painting[0] = yard(deck, Painting.class).getFirst();
				check(test, frame[0].getPos().equals(inYard(test, deck, 1, 4, 2)) && frame[0].getItem().is(Items.DIAMOND), "рамка у %s с %s", frame[0].getPos(), frame[0].getItem());
				check(test, Construct.under(frame[0]) == deck && Construct.under(painting[0]) == deck, "рамка и картина не знают, что висят на корабле");
				near(test, "картина на своём месте", 0, deck.toWorld(painting[0].getBoundingBox()).getCenter().distanceTo(canvas.getCenter()), 1e-3);
				player[0] = guest(test, GameType.SURVIVAL);
				put(player[0], test.absoluteVec(new Vec3(1.5, 4, 4.5)));
			} else {
				player[0].connection.tick();
			}
			if (t == 40) {
				ServerPlayer who = player[0];
				Vec3 middle = deck.toWorld(frame[0].position()), at = who.position();
				who.lookAt(EntityAnchorArgument.Anchor.EYES, middle);
				Vec3 eye = who.getEyePosition(), way = who.getLookAngle().scale(4);
				EntityHitResult seen = ProjectileUtil.getEntityHitResult(who, eye, eye.add(way), who.getBoundingBox().expandTowards(way).inflate(1), EntitySelector.CAN_BE_PICKED, 16);
				check(test, seen != null && seen.getEntity() == frame[0], "прицел видит %s", seen == null ? null : seen.getEntity());
				near(test, "точка прицела", 0, seen.getLocation().distanceTo(middle), 0.1);
				who.connection.handleInteract(ServerboundInteractPacket.createInteractionPacket(frame[0], false, InteractionHand.MAIN_HAND));
				check(test, frame[0].getRotation() == 1, "предмет в рамке не повернулся");
				check(test, who.position() == at, "после визита игрок не на месте");
			} else if (t == 60) {
				Vec3 from = deck.toWorld(frame[0].position().add(0, 0, 1.5)), way = deck.frame().turnOut(new Vec3(0, 0.02, -1.2));
				arrow[0] = new Arrow(level, from.x, from.y, from.z, new ItemStack(Items.ARROW), null);
				arrow[0].setDeltaMovement(way);
				level.addFreshEntity(arrow[0]);
			} else if (t == 66) {
				check(test, frame[0].isAlive() && frame[0].getItem().isEmpty(), "стрела не выбила предмет: %s", frame[0].getItem());
				List<ItemEntity> fallen = level.getEntitiesOfClass(ItemEntity.class, deck.bounds().inflate(2), item -> item.getItem().is(Items.DIAMOND));
				check(test, fallen.size() == 1 && !Yard.contains(fallen.getFirst().getX()), "алмазов в мире: %d", fallen.size());
				fallen.getFirst().discard();
				arrow[0].discard();
			} else if (t == 160) {
				check(test, frame[0].isAlive() && painting[0].isAlive(), "за рейс что-то отвалилось");
				Vec3 blast = deck.toWorld(painting[0].position().add(0, 0, 1));
				level.explode(null, blast.x, blast.y, blast.z, 1, Level.ExplosionInteraction.TNT);
				check(test, !painting[0].isAlive(), "взрыв не сорвал картину");
				level.getEntitiesOfClass(ItemEntity.class, deck.bounds().inflate(3)).forEach(Entity::discard);
				leave(player[0]);
				test.succeed();
			}
		});
	}

	/** Свинья, привязанная к забору на корабле, взлетает вместе с ним, а узел всё время у забора. */
	@GameTest(maxTicks = 160, skyAccess = true)
	public void a_leashed_pig_flies_with_the_ship(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		floor(test);
		fill(test, 1, 3, 1, 3, 3, 3, Blocks.OAK_PLANKS);
		test.setBlock(2, 4, 2, Blocks.OAK_FENCE);
		Mob pig = test.spawn(EntityType.PIG, new Vec3(5.5, 1, 5.5));
		LeashFenceKnotEntity knot = LeashFenceKnotEntity.getOrCreateKnot(level, test.absolutePos(new BlockPos(2, 4, 2)));
		pig.setLeashedTo(knot, true);
		ServerConstruct deck = assemble(test, 1, 3, 1, 3, 4, 3);
		double[] ground = {0}, worst = {0};
		live(test, deck, t -> {
			steer(test, deck, new Vec3(0, t > 10 ? 3 : 0, 0), new Vec3(0, 0.5, 0));
			if (t == 1) {
				check(test, knot.getPos().equals(inYard(test, deck, 2, 4, 2)), "узел завязан у %s", knot.getPos());
				ground[0] = pig.getY();
			}
			check(test, knot.isAlive() && pig.getLeashHolder() == knot, "поводок оборвался на тике %d, до узла %.2f", t, pig.leashDistanceTo(knot));
			worst[0] = Math.max(worst[0], knot.position().distanceTo(deck.toWorld(Vec3.atBottomCenterOf(knot.getPos()).add(0, 0.375, 0))));
			if (t == 110) {
				check(test, worst[0] < 1e-3, "узел отставал от забора на %.4f", worst[0]);
				check(test, pig.getY() > ground[0] + 3, "свинья осталась внизу: %.2f", pig.getY() - ground[0]);
				check(test, LeashFenceKnotEntity.getOrCreateKnot(level, knot.getPos()) == knot, "на том же заборе завязался второй узел");
				pig.dropLeash();
				check(test, !knot.isAlive(), "узел остался без поводка");
				pig.discard();
				level.getEntitiesOfClass(ItemEntity.class, column(test)).forEach(Entity::discard);
				test.succeed();
			}
		});
	}

	/** Корабль, привязанный к счастливому гасту, висит под ним: поводок тянет обоих. Гаста держит на месте проверка, как держал бы всадник. */
	@GameTest(maxTicks = 260, skyAccess = true)
	public void a_ship_hangs_on_a_leash(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		floor(test);
		fill(test, 1, 3, 1, 3, 3, 3, Blocks.OAK_PLANKS);
		test.setBlock(2, 4, 2, Blocks.OAK_FENCE);
		Mob ghast = test.spawnWithNoFreeWill(EntityType.HAPPY_GHAST, new Vec3(2.5, 13, 2.5));
		LeashFenceKnotEntity knot = LeashFenceKnotEntity.getOrCreateKnot(level, test.absolutePos(new BlockPos(2, 4, 2)));
		ghast.setLeashedTo(knot, true);
		Vec3 perch = ghast.position();
		ServerConstruct deck = assemble(test, 1, 3, 1, 3, 4, 3);
		double[] start = {0};
		live(test, deck, t -> {
			ghast.setPos(perch);
			ghast.setDeltaMovement(Vec3.ZERO);
			if (t == 1) {
				start[0] = deck.toWorld(Vec3.atCenterOf(knot.getPos())).y;
			} else if (t == 200) {
				double y = deck.toWorld(Vec3.atCenterOf(knot.getPos())).y;
				check(test, ghast.getLeashHolder() == knot, "поводок оборвался");
				check(test, y > start[0] - 1.5, "корабль упал на %.2f", start[0] - y);
				check(test, deck.velocity().length() < 1, "корабль не успокоился: %s", deck.velocity());
				ghast.dropLeash();
				ghast.discard();
				level.getEntitiesOfClass(ItemEntity.class, column(test)).forEach(Entity::discard);
				test.succeed();
			}
		});
	}
}
