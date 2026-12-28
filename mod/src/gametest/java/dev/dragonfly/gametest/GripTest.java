package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.assemble;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.find;
import static dev.dragonfly.gametest.Shipyard.guest;
import static dev.dragonfly.gametest.Shipyard.launch;
import static dev.dragonfly.gametest.Shipyard.leave;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.near;
import static dev.dragonfly.gametest.Shipyard.open;
import static dev.dragonfly.gametest.Shipyard.put;
import static dev.dragonfly.gametest.Shipyard.steer;

import dev.dragonfly.api.ConstructEvents;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.construct.Grips;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.content.Contents;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.net.GunPayload;
import dev.dragonfly.net.GunPayload.Act;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Quaternionf;

/** Грави-пушка: берёт, несёт, крутит, бросает и закрепляет — и ничего при этом не ломает. Сервер, без окна. */
public class GripTest {
	/** Эти конструкции чужие: их хозяин трогать не разрешил. */
	private static final Set<UUID> PRIVATE = new HashSet<>();

	static {
		ConstructEvents.GRAB.register((player, construct) -> !PRIVATE.contains(construct.uuid()));
	}

	/** Игрок с пушкой. Висит, где поставили: клиента, который бы его уронил, у него нет. */
	private static ServerPlayer gunner(GameTestHelper test, double x, double y, double z) {
		ServerPlayer player = guest(test, GameType.CREATIVE);
		put(player, test.absoluteVec(new Vec3(x, y, z)));
		player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Contents.GRAVITY_GUN));
		return player;
	}

	private static Grips grips(GameTestHelper test) {
		return ServerConstructs.of(test.getLevel()).grips();
	}

	private static Quaternionf turned(Quaterniondc turn) {
		return new Quaternionf(turn);
	}

	/** Эта точка мира — от нуля конструкции. */
	private static Vec3 on(ServerConstruct construct, Vec3 world) {
		return construct.frame().in(world.x, world.y, world.z);
	}

	private static Vec3 place(ServerConstruct construct, Vec3 at) {
		return construct.frame().out(at.x, at.y, at.z);
	}

	/** Берёт её за эту точку, но с места пока не сдвигает. */
	private static void take(GameTestHelper test, ServerPlayer player, ServerConstruct construct, Vec3 at) {
		Vec3 world = place(construct, at);
		player.lookAt(EntityAnchorArgument.Anchor.EYES, world);
		grips(test).act(player, new GunPayload(Act.TAKE, construct.id, at, (float) player.getEyePosition().distanceTo(world), 0, turned(construct.frame().turn())));
	}

	/** Ведёт то, что несёт, в эту точку мира. */
	private static void lead(GameTestHelper test, ServerPlayer player, Vec3 to, Quaterniondc turn) {
		lead(test, player, to, 0, turn);
	}

	/** То же с палубы: поворот — от неё. */
	private static void lead(GameTestHelper test, ServerPlayer player, Vec3 to, long deck, Quaterniondc turn) {
		player.lookAt(EntityAnchorArgument.Anchor.EYES, to);
		grips(test).act(player, GunPayload.held(Act.LEAD, (float) player.getEyePosition().distanceTo(to), deck, turned(turn)));
	}

	private static void act(GameTestHelper test, ServerPlayer player, Act act) {
		grips(test).act(player, GunPayload.held(act, 5, 0, new Quaternionf()));
	}

	/** Площадка с каменным полом и на нём доска 5×1×3. */
	private static ServerConstruct raft(GameTestHelper test, int x, int z) {
		fill(test, 0, 0, 0, 23, 0, 23, Blocks.STONE);
		fill(test, x, 1, z, x + 4, 1, z + 2, Blocks.OAK_PLANKS);
		return assemble(test, x, 1, z, x + 4, 1, z + 2);
	}

	private static int count(ServerConstruct construct, Block block) {
		return (int) construct.cells().longStream().filter(cell -> construct.level().getBlockState(BlockPos.of(cell)).is(block)).count();
	}

	/** Точка, за которую взялись, приходит точно на прицел и там стоит; поворот идёт вокруг неё же. */
	@GameTest(structure = WIDE, maxTicks = 170, skyAccess = true)
	public void what_is_held_comes_to_the_aim(GameTestHelper test) {
		ServerConstruct raft = raft(test, 10, 10);
		ServerPlayer player = gunner(test, 12, 1, 3);
		Vec3 at = on(raft, test.absoluteVec(new Vec3(10.5, 1.9, 10.5))), high = test.absoluteVec(new Vec3(9, 6, 13));
		Quaterniond flat = new Quaterniond(), side = new Quaterniond().rotationYXZ(0.7, 1.2, 0.4);
		double[] strayed = {0};
		live(test, raft, t -> {
			if (t == 5) {
				take(test, player, raft, at);
				check(test, grips(test).held(player) == raft, "не взялась");
			} else if (t == 7) {
				lead(test, player, high, flat);
			} else if (t == 60) {
				near(test, "до прицела", 0, place(raft, at).distanceTo(high), 0.01);
				near(test, "скорость", 0, raft.velocity().length(), 0.02);
				near(test, "поворот", 0, raft.frame().turnTo(flat).length(), 0.005);
				lead(test, player, high, side);
			} else if (t > 60 && t <= 120) {
				strayed[0] = Math.max(strayed[0], place(raft, at).distanceTo(high));
			}
			if (t == 120) {
				near(test, "повернулась", 0, raft.frame().turnTo(side).length(), 0.005);
				near(test, "до прицела", 0, place(raft, at).distanceTo(high), 0.01);
				near(test, "поворачиваясь, ушла", 0, strayed[0], 0.35);
				check(test, count(raft, Blocks.OAK_PLANKS) == 15, "рассыпалась");
				leave(player);
				test.succeed();
			}
		});
	}

	/** Тысяча тонн железа идёт за рукой тяжело, но мимо не проскакивает и не качается. */
	@GameTest(structure = WIDE, maxTicks = 200, skyAccess = true)
	public void a_heavy_one_does_not_overshoot(GameTestHelper test) {
		open(test);
		fill(test, 0, 0, 0, 23, 0, 23, Blocks.STONE);
		fill(test, 9, 1, 9, 14, 3, 14, Blocks.IRON_BLOCK);
		ServerConstruct slab = assemble(test, 9, 1, 9, 14, 3, 14);
		ServerPlayer player = gunner(test, 12, 1, 2);
		Vec3 at = on(slab, test.absoluteVec(new Vec3(11.5, 2.5, 9.1))), start = test.absoluteVec(new Vec3(11.5, 2.5, 9.1)), high = start.add(0, 14, 0);
		double[] top = {0};
		int[] came = {0};
		live(test, slab, t -> {
			if (t == 5) {
				take(test, player, slab, at);
			} else if (t == 7) {
				lead(test, player, high, new Quaterniond());
			} else if (t > 7) {
				double left = high.y - place(slab, at).y;
				top[0] = Math.max(top[0], -left);
				if (came[0] == 0 && left < 0.1) {
					came[0] = t - 7;
				}
			}
			if (t == 150) {
				check(test, slab.mass() > 8e5, "весит всего %s", slab.mass());
				check(test, came[0] > 15 && came[0] < 80, "14 блоков за %s тиков", came[0]);
				near(test, "проскочила", 0, top[0], 0.05);
				near(test, "до прицела", 0, place(slab, at).distanceTo(high), 0.02);
				near(test, "качается", 0, slab.velocity().length() + slab.spin().length(), 0.02);
				leave(player);
				test.succeed();
			}
		});
	}

	/** Столбик в один блок для ноши — стена, даже если повёрнутая наискось она упёрлась в него самой серединой грани. */
	@GameTest(structure = WIDE, maxTicks = 140, skyAccess = true)
	public void what_is_held_does_not_go_through_a_pillar(GameTestHelper test) {
		fill(test, 0, 0, 0, 23, 0, 23, Blocks.STONE);
		fill(test, 12, 5, 12, 12, 9, 12, Blocks.BLUE_WOOL);
		fill(test, 12, 1, 12, 12, 1, 12, Blocks.IRON_BLOCK);
		ServerConstruct block = assemble(test, 12, 1, 12, 12, 1, 12);
		ServerPlayer player = gunner(test, 12.5, 1, 5);
		Vec3 at = on(block, test.absoluteVec(new Vec3(12.5, 1.5, 12.5))), below = test.absoluteVec(new Vec3(12.5, 3, 12.5)), inside = below.add(0, 4, 0);
		double[] highest = {Double.NEGATIVE_INFINITY};
		live(test, block, t -> {
			if (t == 5) {
				take(test, player, block, at);
			} else if (t == 7 || t == 50) {
				lead(test, player, t == 7 ? below : inside, new Quaterniond().rotationY(Math.PI / 4));
			} else if (t > 50) {
				highest[0] = Math.max(highest[0], place(block, at).y);
			}
			if (t == 110) {
				near(test, "середина — в полублоке под столбиком", below.y + 1.5, highest[0], 0.02);
				leave(player);
				test.succeed();
			}
		});
	}

	/** Пока её несут, стекло на пути цело, хоть и бьют в него со всего маху. А брошенная его разбивает. */
	@GameTest(structure = WIDE, maxTicks = 160, skyAccess = true)
	public void carried_it_breaks_nothing_thrown_it_does(GameTestHelper test) {
		ServerConstruct raft = raft(test, 2, 10);
		fill(test, 18, 1, 5, 18, 7, 18, Blocks.GLASS);
		int glass = find(test, Blocks.GLASS).size();
		ServerPlayer player = gunner(test, 4, 4, 3);
		Vec3 at = on(raft, test.absoluteVec(new Vec3(4.5, 1.9, 11.5)));
		live(test, raft, t -> {
			if (t == 5) {
				take(test, player, raft, at);
			} else if (t == 7) {
				lead(test, player, test.absoluteVec(new Vec3(4, 4, 11.5)), new Quaterniond());
			} else if (t == 40) {
				// за стекло: дойти она туда не может и упирается в него изо всех сил
				lead(test, player, test.absoluteVec(new Vec3(40, 4, 11.5)), new Quaterniond());
			} else if (t == 80) {
				check(test, grips(test).held(player) == raft, "вырвалась");
				check(test, raft.bounds().maxX > test.absoluteVec(new Vec3(17.9, 0, 0)).x, "до стекла не дошла");
				check(test, find(test, Blocks.GLASS).size() == glass && count(raft, Blocks.OAK_PLANKS) == 15, "что-то сломалось");
				lead(test, player, test.absoluteVec(new Vec3(4, 4, 11.5)), new Quaterniond());
			} else if (t == 115) {
				Vec3 here = place(raft, at);
				put(player, here.subtract(6, player.getEyeHeight(), 0));
				player.lookAt(EntityAnchorArgument.Anchor.EYES, here);
				act(test, player, Act.THROW);
				check(test, grips(test).held(player) == null, "не бросилась");
			} else if (t == 117) {
				check(test, raft.velocity().x > 25, "летит со скоростью %s", raft.velocity());
			} else if (t == 140) {
				check(test, find(test, Blocks.GLASS).size() < glass, "брошенная стекла не разбила");
				leave(player);
				test.succeed();
			}
		});
	}

	/** Закреплённая висит в воздухе сама, и толчок её не сдвинет, а взятая снова едет. */
	@GameTest(structure = WIDE, maxTicks = 170, skyAccess = true)
	public void a_pinned_one_hangs_by_itself(GameTestHelper test) {
		ServerConstruct raft = raft(test, 10, 10);
		ServerPlayer player = gunner(test, 12, 1, 3);
		Vec3 at = on(raft, test.absoluteVec(new Vec3(12.5, 1.9, 11.5))), high = test.absoluteVec(new Vec3(12, 5, 12));
		Quaterniond tilted = new Quaterniond().rotationZ(0.5);
		Frame[] hung = {null};
		double[] height = {0};
		live(test, raft, t -> {
			if (t == 5) {
				take(test, player, raft, at);
			} else if (t == 7) {
				lead(test, player, high, tilted);
			} else if (t == 30) {
				// ещё в пути: закрепляют и на ходу
				lead(test, player, high.add(0, 1, 0), tilted);
			} else if (t == 32) {
				act(test, player, Act.PIN);
				check(test, raft.pinned() && grips(test).held(player) == null, "не закрепилась");
				hung[0] = raft.frame();
			} else if (t == 40) {
				grips(test).act(player, GunPayload.aimed(Act.PUSH, raft.id, at));
			} else if (t == 70) {
				check(test, raft.frame().pose().equals(hung[0].pose()), "сдвинулась: %s, была %s", raft.frame().pose(), hung[0].pose());
				near(test, "скорость", 0, raft.velocity().length() + raft.spin().length(), 0);
				take(test, player, raft, at);
				check(test, !raft.pinned() && grips(test).held(player) == raft, "не взялась");
			} else if (t == 72) {
				lead(test, player, high, new Quaterniond());
			} else if (t == 110) {
				near(test, "до прицела", 0, place(raft, at).distanceTo(high), 0.01);
				act(test, player, Act.PIN);
			} else if (t == 115) {
				// отпустить закреплённую можно и не беря
				grips(test).act(player, GunPayload.aimed(Act.PIN, raft.id, at));
				check(test, !raft.pinned(), "не открепилась");
				height[0] = place(raft, raft.center()).y;
			} else if (t == 150) {
				check(test, place(raft, raft.center()).y < height[0] - 2, "не упала");
				leave(player);
				test.succeed();
			}
		});
	}

	/** Сломали посередине — в руке остался тот кусок, за который держались, а другой упал. */
	@GameTest(structure = WIDE, maxTicks = 120, skyAccess = true)
	public void the_hand_keeps_its_piece(GameTestHelper test) {
		fill(test, 0, 0, 0, 23, 0, 23, Blocks.STONE);
		fill(test, 5, 1, 11, 17, 1, 11, Blocks.OAK_PLANKS);
		ServerConstruct beam = assemble(test, 5, 1, 11, 17, 1, 11);
		ServerPlayer player = gunner(test, 12, 1, 2);
		// за короткий конец: прежней конструкцией останется длинный
		Vec3 at = on(beam, test.absoluteVec(new Vec3(5.5, 1.5, 11.5))), high = test.absoluteVec(new Vec3(6, 6, 11.5));
		live(test, beam, t -> {
			if (t == 5) {
				take(test, player, beam, at);
			} else if (t == 7) {
				lead(test, player, high, new Quaterniond());
			} else if (t == 60) {
				BlockPos cell = beam.zero.offset(BlockPos.containing(at)).offset(4, 0, 0);
				check(test, test.getLevel().getBlockState(cell).is(Blocks.OAK_PLANKS), "балка не там");
				test.getLevel().removeBlock(cell, false);
			} else if (t == 100) {
				ServerConstruct piece = grips(test).held(player);
				check(test, piece != null && piece != beam && count(piece, Blocks.OAK_PLANKS) == 4, "в руке не тот кусок: %s", piece == null ? "ничего" : count(piece, Blocks.OAK_PLANKS));
				near(test, "до прицела", 0, place(piece, at).distanceTo(high), 0.05);
				check(test, Grips.holder(beam) == null && place(beam, beam.center()).y < place(piece, piece.center()).y - 2, "остальное не упало");
				leave(player);
				test.succeed();
			}
		});
	}

	/** Чужое, занятое, своя палуба, бессмысленные числа, пустая рука — не берётся. Убрал пушку — выпало. */
	@GameTest(structure = WIDE, maxTicks = 120, skyAccess = true)
	public void not_everything_can_be_taken(GameTestHelper test) {
		ServerConstruct raft = raft(test, 10, 10);
		ServerPlayer player = gunner(test, 12, 1, 3), other = gunner(test, 6, 1, 6);
		Vec3 at = on(raft, test.absoluteVec(new Vec3(12.5, 1.9, 11.5)));
		live(test, raft, t -> {
			if (t == 5) {
				PRIVATE.add(raft.uuid);
				take(test, player, raft, at);
				check(test, grips(test).held(player) == null, "взялась чужая");
				PRIVATE.remove(raft.uuid);
				grips(test).act(player, new GunPayload(Act.TAKE, raft.id, at, Float.NaN, 0, new Quaternionf()));
				grips(test).act(player, new GunPayload(Act.TAKE, raft.id, new Vec3(Double.NaN, 0, 0), 5, 0, new Quaternionf()));
				grips(test).act(player, new GunPayload(Act.TAKE, raft.id, at, 5, 0, new Quaternionf(0, 0, 0, 0)));
				grips(test).act(player, new GunPayload(Act.TAKE, raft.id, at.add(0, 50, 0), 5, 0, new Quaternionf()));
				grips(test).act(player, new GunPayload(Act.TAKE, raft.id + 1, at, 5, 0, new Quaternionf()));
				for (Act act : Act.values()) {
					act(test, player, act);
				}
				check(test, grips(test).held(player) == null, "взялась по бессмысленным числам");
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
				take(test, player, raft, at);
				check(test, grips(test).held(player) == null, "взялась палкой");
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Contents.GRAVITY_GUN));
				take(test, player, raft, at);
				take(test, other, raft, at);
				check(test, grips(test).held(player) == raft && grips(test).held(other) == null && Grips.holder(raft) == player, "отняли");
			} else if (t == 7) {
				lead(test, player, test.absoluteVec(new Vec3(12, 5, 12)), new Quaterniond());
			} else if (t == 50) {
				check(test, raft.bounds().minY > test.absoluteVec(new Vec3(0, 3, 0)).y, "не поднялась");
				player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
			} else if (t == 52) {
				check(test, grips(test).held(player) == null, "держится пустой рукой");
				take(test, other, raft, at);
				check(test, grips(test).held(other) == raft, "второму не далась");
				act(test, other, Act.DROP);
				check(test, grips(test).held(other) == null, "не отпускается");
			} else if (t == 90) {
				check(test, raft.bounds().minY < test.absoluteVec(new Vec3(0, 1.2, 0)).y, "не упала");
				leave(player);
				leave(other);
				test.succeed();
			}
		});
	}

	/** Корабль идёт по кругу и поворачивает, а ноша у стоящего на нём — как вкопанная: и на прицеле, и вровень с палубой. */
	@GameTest(structure = WIDE, maxTicks = 140, skyAccess = true)
	public void it_keeps_up_with_the_deck(GameTestHelper test) {
		open(test);
		fill(test, 0, 0, 0, 23, 0, 23, Blocks.STONE);
		fill(test, 6, 3, 10, 10, 3, 14, Blocks.OAK_PLANKS);
		fill(test, 15, 1, 11, 17, 1, 13, Blocks.OAK_PLANKS);
		ServerConstruct raft = assemble(test, 15, 1, 11, 17, 1, 13), ship = launch(test, 6, 3, 10);
		ServerPlayer player = gunner(test, 8.5, 4.02, 12.5);
		Vec3 pivot = test.absoluteVec(new Vec3(12.5, 0, 12.5)), at = on(raft, test.absoluteVec(new Vec3(15.2, 1.5, 12.5)));
		Quaterniond half = new Quaterniond().rotationY(0.5);
		double[] worst = {0, 0};
		int[] measured = {0};
		live(test, raft, t -> {
			// вокруг середины площадки, понемногу разгоняясь до одного радиана в секунду; рывок сбил бы игрока с ног
			player.connection.tick();
			double rate = Math.clamp((t - 40) / 20.0, 0, 1);
			Vec3 center = ship.center(), arm = ship.frame().out(center.x, center.y, center.z).subtract(pivot);
			steer(test, ship, new Vec3(0, rate, 0).cross(new Vec3(arm.x, 0, arm.z)), new Vec3(0, rate, 0));
			if (t == 5) {
				check(test, Ride.host(player) == ship, "игрок не на палубе");
				take(test, player, raft, at);
			} else if (t == 7) {
				lead(test, player, test.absoluteVec(new Vec3(15, 5, 12.5)), ship.id, half);
			} else if (t > 70 && t <= 125) {
				check(test, Ride.host(player) == ship && grips(test).held(player) == raft, "упал с палубы или выронил");
				Vec3 eyes = player.getEyePosition(), aim = player.getLookAngle();
				worst[0] = Math.max(worst[0], place(raft, at).subtract(eyes).cross(aim).length());
				worst[1] = Math.max(worst[1], raft.frame().turnTo(ship.frame().turn().mul(half, new Quaterniond())).length());
				measured[0]++;
			}
			if (t == 125) {
				check(test, measured[0] > 50 && ship.spin().length() > 0.9, "корабль не поворачивает: %s", ship.spin());
				near(test, "отстала от прицела", 0, worst[0], 0.1);
				near(test, "отстала от поворота палубы", 0, worst[1], 0.03);
				check(test, raft.spin().length() > 0.9, "а сама не поворачивается: %s", raft.spin());
				// палубы не стало — ноша остаётся, как была
				ServerConstructs.of(test.getLevel()).discard(ship);
			} else if (t == 127) {
				check(test, grips(test).held(player) == raft, "вместе с палубой пропала и ноша");
				leave(player);
				test.succeed();
			}
		});
	}

	private static Cow cow(GameTestHelper test) {
		Cow cow = test.spawn(EntityType.COW, new Vec3(13.5, 1, 11.5));
		cow.removeAllGoals(goal -> true);
		return cow;
	}

	/** Ранена ли корова тем, что нёс или бросил этот игрок. */
	private static void hurt(GameTestHelper test, Cow cow, ServerPlayer by) {
		DamageSource last = cow.getLastDamageSource();
		check(test, cow.getHealth() < cow.getMaxHealth() && last != null, "корова цела");
		check(test, last.getEntity() == by && last.getMsgId().equals("dragonfly.hurled"), "виноват %s: %s", last.getEntity(), last);
	}

	/** Несут бережно — корову только отодвигает. С размаху или брошенная — сбивает, и виноват в этом тот, у кого пушка. */
	@GameTest(structure = WIDE, maxTicks = 240, skyAccess = true)
	public void carried_gently_it_hurts_nobody(GameTestHelper test) {
		ServerConstruct raft = raft(test, 2, 10);
		ServerPlayer player = gunner(test, 4, 4, 3);
		Vec3 at = on(raft, test.absoluteVec(new Vec3(4.5, 1.5, 11.5))), near = test.absoluteVec(new Vec3(4, 2, 11.5));
		Cow[] cow = {null};
		double[] stood = {0};
		live(test, raft, t -> {
			if (t == 5) {
				take(test, player, raft, at);
			} else if (t == 7) {
				lead(test, player, near, new Quaterniond());
			} else if (t == 30) {
				cow[0] = cow(test);
				stood[0] = cow[0].getX();
			} else if (t > 30 && t <= 105) {
				lead(test, player, near.add((t - 30) * 0.15, 0, 0), new Quaterniond());
			} else if (t == 110) {
				check(test, cow[0].getX() > stood[0] + 2, "корову не задело: стояла на %.2f, теперь на %.2f", stood[0], cow[0].getX());
				check(test, cow[0].getHealth() == cow[0].getMaxHealth(), "несомая бережно ранила: осталось %s", cow[0].getHealth());
				cow[0].discard();
				lead(test, player, near, new Quaterniond());
			} else if (t == 140) {
				cow[0] = cow(test);
			} else if (t == 143) {
				lead(test, player, test.absoluteVec(new Vec3(19, 2, 11.5)), new Quaterniond());
			} else if (t == 165) {
				hurt(test, cow[0], player);
				cow[0].discard();
				lead(test, player, near, new Quaterniond());
			} else if (t == 200) {
				cow[0] = cow(test);
				Vec3 here = place(raft, at);
				put(player, here.subtract(6, player.getEyeHeight(), 0));
				player.lookAt(EntityAnchorArgument.Anchor.EYES, here);
				act(test, player, Act.THROW);
				check(test, grips(test).thrower(raft) == player, "кто бросил, забыто");
			} else if (t == 215) {
				hurt(test, cow[0], player);
				leave(player);
				test.succeed();
			}
		});
	}

	/** Толчок в край её и сдвигает, и закручивает — но не как волчок. */
	@GameTest(structure = WIDE, maxTicks = 40, skyAccess = true)
	public void a_push_goes_along_the_look(GameTestHelper test) {
		ServerConstruct raft = raft(test, 10, 10);
		ServerPlayer player = gunner(test, 10.5, 0.4, 3);
		Vec3 at = on(raft, test.absoluteVec(new Vec3(10.2, 1.9, 10.1)));
		live(test, raft, t -> {
			if (t == 5) {
				player.lookAt(EntityAnchorArgument.Anchor.EYES, place(raft, at));
				grips(test).act(player, GunPayload.aimed(Act.PUSH, raft.id, at));
				// второй щелчок сразу — пушка ещё не отдохнула
				grips(test).act(player, GunPayload.aimed(Act.PUSH, raft.id, at));
			} else if (t == 7) {
				check(test, raft.velocity().z > 8 && raft.velocity().length() < 15, "летит %s", raft.velocity());
				check(test, raft.spin().length() > 0.5 && raft.spin().length() < 3.5, "вертится %s", raft.spin());
				leave(player);
				test.succeed();
			}
		});
	}
}
