package dev.dragonfly.cookbook.gametest;

import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.Blueprint;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.physics.Hook;
import dev.dragonfly.api.physics.Joint;
import dev.dragonfly.api.physics.Rope;
import dev.dragonfly.cookbook.Claims;
import dev.dragonfly.cookbook.Cookbook;
import dev.dragonfly.cookbook.Homes;
import dev.dragonfly.cookbook.Meteor;
import dev.dragonfly.cookbook.Owners;
import dev.dragonfly.cookbook.ShipNames;
import dev.dragonfly.cookbook.Snake;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Каждый рецепт делает то, что обещает. Видно отсюда только открытое — то же, что и чужому аддону. */
public class RecipesTest {
	private static final double FALL = 9.81;

	private static BlockPos at(GameTestHelper test, int x, int y, int z) {
		return test.absolutePos(new BlockPos(x, y, z));
	}

	private static void fill(GameTestHelper test, int x1, int y1, int z1, int x2, int y2, int z2, Block block) {
		BlockPos.betweenClosed(x1, y1, z1, x2, y2, z2).forEach(pos -> test.setBlock(pos, block));
	}

	/** Убирает стены площадки: они из невидимых барьеров, и всё, что летит сбоку, разбилось бы о них. */
	private static void open(GameTestHelper test) {
		for (BlockPos pos : BlockPos.betweenClosed(at(test, -1, 0, -1), at(test, 8, 8, 8))) {
			if (test.getLevel().getBlockState(pos).is(Blocks.BARRIER)) {
				test.getLevel().removeBlock(pos, false);
			}
		}
	}

	private static BlockState facing(Block block, Direction way) {
		return block.defaultBlockState().setValue(BlockStateProperties.FACING, way);
	}

	private static void check(GameTestHelper test, boolean good, String what, Object... parts) {
		test.assertTrue(good, Component.literal(what.formatted(parts)));
	}

	private static void near(GameTestHelper test, String what, double expected, double actual, double error) {
		check(test, Math.abs(expected - actual) <= error, "%s: ждали %.3f, вышло %.3f", what, expected, actual);
	}

	/** Игрок без клиента. Стоит там, куда поставили. */
	private static ServerPlayer player(GameTestHelper test, Vec3 at) {
		ServerPlayer player = test.makeMockServerPlayerInLevel();
		player.teleportTo(at.x, at.y, at.z);
		return player;
	}

	/** Щёлкает по этому блоку сверху. */
	private static void click(ServerPlayer player, ItemStack with, BlockPos pos) {
		player.setItemInHand(InteractionHand.MAIN_HAND, with);
		player.gameMode.useItemOn(player, player.level(), with, InteractionHand.MAIN_HAND, new BlockHitResult(Construct.toWorld(player.level(), Vec3.atCenterOf(pos).add(0, 0.5, 0)), Direction.UP, pos, false));
	}

	private static void leave(ServerPlayer player) {
		player.level().getServer().getPlayerList().remove(player);
	}

	/** Убирает за собой всё, что ещё движется рядом. */
	private static void done(GameTestHelper test) {
		Construct.near(test.getLevel(), test.getBounds().inflate(2, 0, 2).expandTowards(0, 200, 0)).forEach(Construct::remove);
		test.succeed();
	}

	/** Каждый тик, пока не упадёт или не закончит. */
	private interface Script {
		void tick(int t) throws AssemblyException;
	}

	private static void play(GameTestHelper test, Script script) {
		int[] tick = {0};
		test.onEachTick(() -> {
			if (tick[0] >= 0) {
				int t = ++tick[0];
				tick[0] = -1;
				try {
					script.tick(t);
				} catch (AssemblyException refused) {
					throw test.assertionException(refused.reason());
				}
				tick[0] = t;
			}
		});
	}

	/**
	 * Будит мир на пути: вдали от игроков он стоит, и конструкции вместе с ним. Уснёт он сам, когда проверка кончится. Кто летает далеко, у того своё
	 * окружение: такие проверки идут по одной, и соседи не уберут летящего вместе со своим и не усыпят под ним мир.
	 */
	private static List<ChunkPos> wake(GameTestHelper test, BlockPos from, BlockPos to) {
		List<ChunkPos> way = ChunkPos.rangeClosed(new ChunkPos(from), new ChunkPos(to)).toList();
		way.forEach(chunk -> test.getLevel().setChunkForced(chunk.x, chunk.z, true));
		return way;
	}

	/** Начинает, когда путь проснётся: на занятой машине чанки грузятся дольше, чем корабль летит. */
	private static Script awake(GameTestHelper test, List<ChunkPos> way, Script script) {
		int[] from = {0};
		return t -> {
			if (from[0] == 0 && way.stream().allMatch(chunk -> test.getLevel().isPositionEntityTicking(chunk.getMiddleBlockPosition(0)))) {
				from[0] = t;
			}
			if (from[0] > 0) {
				script.tick(t - from[0] + 1);
			}
		};
	}

	/** Без единой строчки кода: сколько весит свой блок, сказано в датапаке. */
	@GameTest
	public void a_cork_weighs_what_its_file_says(GameTestHelper test) throws AssemblyException {
		test.setBlock(3, 1, 3, Cookbook.CORK);
		Construct cork = Construct.launch(test.getLevel(), at(test, 3, 1, 3));
		near(test, "масса пробки", 240, cork.body().mass(), 1e-3);
		done(test);
	}

	/** Перо подбрасывает и лёгкий плот, и тяжёлый одинаково: на пять блоков в секунду. */
	@GameTest(maxTicks = 60, skyAccess = true)
	public void a_feather_tosses_the_raft(GameTestHelper test) throws AssemblyException {
		fill(test, 0, 0, 0, 7, 0, 7, Blocks.STONE);
		fill(test, 2, 1, 2, 4, 1, 4, Blocks.STONE_BRICKS);
		Construct raft = Construct.launch(test.getLevel(), at(test, 3, 1, 3));
		ServerPlayer player = player(test, Vec3.atBottomCenterOf(at(test, 3, 2, 3)));
		play(test, t -> {
			if (t == 10) {
				check(test, Construct.under(player) == raft, "игрок стоит на %s", Construct.under(player));
				ItemStack feather = new ItemStack(Items.FEATHER);
				player.setItemInHand(InteractionHand.MAIN_HAND, feather);
				player.gameMode.useItem(player, player.level(), feather, InteractionHand.MAIN_HAND);
			} else if (t == 12) {
				near(test, "скорость плота", 5 - FALL * 0.05, raft.velocity().y, FALL * 0.051);
				leave(player);
				done(test);
			}
		});
	}

	/** Первый щелчок стержнем спускает, второй — сажает. По земле стержнем стучи не стучи. */
	@GameTest(maxTicks = 200, skyAccess = true)
	public void a_wand_launches_and_lands(GameTestHelper test) {
		fill(test, 0, 0, 0, 7, 0, 7, Blocks.STONE);
		fill(test, 2, 1, 2, 4, 1, 4, Blocks.OAK_PLANKS);
		BlockPos middle = at(test, 3, 1, 3);
		ServerPlayer player = player(test, Vec3.atBottomCenterOf(at(test, 1, 1, 3)));
		play(test, t -> {
			Construct raft = Construct.near(test.getLevel(), test.getBounds()).stream().findFirst().orElse(null);
			if (t == 5) {
				click(player, new ItemStack(Items.BREEZE_ROD), at(test, 0, 0, 0));
				check(test, Construct.near(test.getLevel(), test.getBounds()).isEmpty(), "поехала земля");
				click(player, new ItemStack(Items.BREEZE_ROD), middle);
				test.assertBlockPresent(Blocks.AIR, 3, 1, 3);
			} else if (t == 30) {
				check(test, raft != null, "плот не поехал");
				click(player, new ItemStack(Items.BREEZE_ROD), raft.toYard(middle));
			} else if (t > 30 && raft == null) {
				test.assertBlockPresent(Blocks.OAK_PLANKS, 3, 1, 3);
				leave(player);
				done(test);
			}
		});
	}

	/** Хозяин — тот, кто собрал. Чужой не сломает, не посадит и не отделит, а кусок остаётся за хозяином. */
	@GameTest(maxTicks = 60, skyAccess = true)
	public void a_ship_knows_its_owner(GameTestHelper test) throws AssemblyException {
		ServerLevel level = test.getLevel();
		level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack(), "gamerule dragonfly_cookbook:owners true");
		fill(test, 0, 0, 0, 7, 0, 7, Blocks.STONE);
		fill(test, 1, 1, 3, 5, 1, 3, Blocks.OAK_PLANKS);
		ServerPlayer owner = player(test, Vec3.atBottomCenterOf(at(test, 3, 1, 5))), other = player(test, Vec3.atBottomCenterOf(at(test, 3, 1, 1)));
		Construct ship = Construct.launch(level, at(test, 3, 1, 3), owner);
		play(test, t -> {
			if (t == 5) {
				BlockPos edge = ship.toYard(at(test, 5, 1, 3));
				check(test, owner.getUUID().equals(ship.get(Owners.OWNER)), "хозяин — %s", ship.get(Owners.OWNER));
				check(test, !other.gameMode.destroyBlock(edge) && level.getBlockState(edge).is(Blocks.OAK_PLANKS), "чужой сломал");
				try {
					ship.land(other);
					check(test, false, "чужой посадил");
				} catch (AssemblyException refused) {
					check(test, ship.exists(), "чужой посадил, хоть ему и отказали");
				}
				Construct piece = ship.split(List.of(edge));
				check(test, owner.getUUID().equals(piece.get(Owners.OWNER)), "у куска хозяин — %s", piece.get(Owners.OWNER));
				check(test, owner.gameMode.destroyBlock(ship.toYard(at(test, 1, 1, 3))), "хозяин своё сломать не смог");
				leave(owner);
				leave(other);
				done(test);
			}
		});
	}

	/** В защищённое можно врезаться, но цело оно останется, а такое же рядом — нет. И увезти его нельзя. */
	@GameTest(maxTicks = 60, skyAccess = true)
	public void claimed_land_stands_any_blow(GameTestHelper test) throws AssemblyException {
		ServerLevel level = test.getLevel();
		fill(test, 1, 2, 3, 2, 2, 3, Blocks.GLASS);
		fill(test, 5, 2, 3, 6, 2, 3, Blocks.GLASS);
		Claims.of(level).add(level, BoundingBox.fromCorners(at(test, 0, 0, 0), at(test, 3, 7, 7)));
		try {
			Construct.launch(level, at(test, 1, 2, 3));
			check(test, false, "защищённое поехало");
		} catch (AssemblyException refused) {
			test.assertBlockPresent(Blocks.GLASS, 1, 2, 3);
		}
		for (int x : new int[] {1, 5}) {
			Construct hammer = Construct.build(level, new Blueprint().set(BlockPos.ZERO, Blocks.IRON_BLOCK.defaultBlockState()), Vec3.atCenterOf(at(test, x, 6, 3)));
			hammer.body().setVelocity(new Vec3(0, -30, 0));
		}
		play(test, t -> {
			if (t == 20) {
				test.assertBlockPresent(Blocks.GLASS, 1, 2, 3);
				test.assertBlockNotPresent(Blocks.GLASS, 5, 2, 3);
				done(test);
			}
		});
	}

	/** Бирка с именем называет корабль и тратится. */
	@GameTest(maxTicks = 40, skyAccess = true)
	public void a_name_tag_names_the_ship(GameTestHelper test) throws AssemblyException {
		test.setBlock(3, 1, 3, Blocks.OAK_PLANKS);
		Construct ship = Construct.launch(test.getLevel(), at(test, 3, 1, 3));
		ServerPlayer player = player(test, Vec3.atBottomCenterOf(at(test, 1, 1, 3)));
		ItemStack tag = new ItemStack(Items.NAME_TAG);
		click(player, tag, ship.toYard(at(test, 3, 1, 3)));
		check(test, ship.get(ShipNames.NAME).isEmpty(), "бирка без имени назвала корабль «%s»", ship.get(ShipNames.NAME));
		tag.set(DataComponents.CUSTOM_NAME, Component.literal("Стрекоза"));
		click(player, tag, ship.toYard(at(test, 3, 1, 3)));
		check(test, ship.get(ShipNames.NAME).equals("Стрекоза"), "корабль зовут «%s»", ship.get(ShipNames.NAME));
		leave(player);
		done(test);
	}

	/** Дом запомнили на земле, потом он стал кораблём и уплыл — а вернуться в него всё равно можно. */
	@GameTest(maxTicks = 80, skyAccess = true)
	public void home_is_home_even_afloat(GameTestHelper test) throws AssemblyException {
		ServerLevel level = test.getLevel();
		fill(test, 2, 1, 2, 4, 1, 4, Blocks.OAK_PLANKS);
		ServerPlayer player = player(test, Vec3.atBottomCenterOf(at(test, 3, 2, 3)));
		Homes homes = Homes.of(level);
		homes.set(player);
		player.teleportTo(at(test, 0, 0, 0).getX(), at(test, 0, 3, 0).getY(), at(test, 0, 0, 0).getZ());
		Construct ship = Construct.launch(level, at(test, 3, 1, 3));
		BlockPos floor = ship.toYard(at(test, 3, 1, 3));
		ship.body().setVelocity(new Vec3(0, 12, 0));
		play(test, t -> {
			if (t == 15) {
				Vec3 there = ship.toWorld(Vec3.atBottomCenterOf(floor.above()));
				check(test, there.y > at(test, 3, 5, 3).getY(), "корабль не улетел");
				check(test, homes.go(player), "дома больше нет");
				near(test, "до дома", 0, player.position().distanceTo(there), 0.01);
				ship.remove();
			} else if (t == 18) {
				check(test, !homes.go(player), "вернулся в дом, которого нет");
				leave(player);
				done(test);
			}
		});
	}

	//region test
	/** Двигатель разгоняет корабль ровно с той силой, какую обещает, — за вычетом веса. */
	@GameTest(maxTicks = 40, skyAccess = true)
	public void a_thruster_lifts_its_ship(GameTestHelper test) throws AssemblyException {
		ServerLevel level = test.getLevel();
		BlockPos pos = test.absolutePos(new BlockPos(3, 1, 3));
		// двигатель смотрит вверх, а сигнал ему даёт блок красного камня снизу
		level.setBlockAndUpdate(pos, Cookbook.THRUSTER.defaultBlockState());
		level.setBlockAndUpdate(pos.below(), Blocks.REDSTONE_BLOCK.defaultBlockState());
		Construct ship = Construct.launch(level, pos);
		double[] before = {0};
		test.runAtTickTime(5, () -> before[0] = ship.velocity().y);
		test.runAtTickTime(15, () -> {
			double expected = (150_000 / ship.body().mass() - 9.81) * 0.5, gained = ship.velocity().y - before[0];
			ship.remove();
			// чуть меньше расчётного: тормозит воздух
			test.assertTrue(Math.abs(gained - expected) < 0.05,
					Component.literal("за полсекунды набрал " + gained + ", а должен " + expected));
			test.succeed();
		});
	}
	//endregion

	/**
	 * Дирижабль: шары держат, винты тянут, а как раздать это между ними, решает корабль. Никто не правит — висит на месте. Рулевой нажал — полетел,
	 * отпустил — снова встал.
	 */
	@GameTest(maxTicks = 4000, skyAccess = true, environment = "dragonfly_cookbook-test:airship")
	public void an_airship_obeys_its_pilot(GameTestHelper test) throws AssemblyException {
		open(test);
		ServerLevel level = test.getLevel();
		fill(test, 2, 1, 2, 4, 1, 6, Blocks.OAK_PLANKS);
		for (int x : new int[] {2, 4}) {
			fill(test, x, 2, 2, x, 3, 2, Blocks.OAK_LOG);
			// смотрят назад, а нос — на север: в какую сторону их крутить, разберётся штурвал
			level.setBlockAndUpdate(at(test, x, 2, 6), facing(Cookbook.PROPELLER, Direction.SOUTH));
		}
		// этот — поперёк, чтобы не заносило на поворотах
		level.setBlockAndUpdate(at(test, 3, 2, 3), facing(Cookbook.PROPELLER, Direction.EAST));
		fill(test, 2, 4, 2, 4, 4, 6, Cookbook.BALLOON);
		level.setBlockAndUpdate(at(test, 3, 2, 4), Cookbook.HELM.defaultBlockState());
		Construct ship = Construct.launch(level, at(test, 3, 1, 3));
		BlockPos helm = ship.toYard(at(test, 3, 2, 4)), floor = ship.toYard(at(test, 3, 1, 5));
		Vec3 home = ship.body().center();
		ServerPlayer player = player(test, Vec3.atBottomCenterOf(at(test, 3, 2, 5)));
		List<ChunkPos> way = wake(test, at(test, -30, 0, -50), at(test, 50, 0, 8));
		play(test, awake(test, way, t -> {
			// без клиента игрока никто не несёт: ставим его на палубу сами
			Vec3 feet = ship.toWorld(Vec3.atBottomCenterOf(floor.above())), bow = ship.turnToWorld(Direction.NORTH);
			player.teleportTo(feet.x, feet.y, feet.z);
			double up = ship.turnToWorld(Direction.UP).y;
			check(test, t < 3 || up > 0.995, "на тике %d палуба накренилась: %.4f", t, up);
			if (t == 40) {
				near(test, "висит на месте", 0, ship.body().center().distanceTo(home), 0.05);
				click(player, ItemStack.EMPTY, helm);
				near(test, "ноги у рулевого", 0, player.getAttributeValue(Attributes.MOVEMENT_SPEED), 0);
				player.setLastClientInput(new Input(false, false, false, false, true, false, false));
			} else if (t == 100) {
				near(test, "вверх", 5, ship.velocity().y, 0.3);
				player.setLastClientInput(Input.EMPTY);
			} else if (t == 140) {
				near(test, "не вверх", 0, ship.velocity().y, 0.2);
				player.setLastClientInput(new Input(true, false, false, false, false, false, false));
			} else if (t == 180) {
				check(test, ship.velocity().dot(bow) > 6, "за две секунды разогнался до %.2f", ship.velocity().dot(bow));
				near(test, "высоту держит", 0, ship.velocity().y, 0.1);
				player.setLastClientInput(new Input(true, false, false, true, false, false, false));
			} else if (t == 220) {
				near(test, "поворот вправо", -30, ship.body().spin().y, 1);
				check(test, bow.x > 0.7, "нос смотрит на восток на %.2f", bow.x);
				player.setLastClientInput(new Input(true, false, false, true, false, true, false));
			} else if (t == 225) {
				check(test, player.getAttributeValue(Attributes.MOVEMENT_SPEED) > 0.05, "присел, а ноги всё стоят");
			} else if (t == 340) {
				near(test, "отпустили — встал, и вбок не несёт", 0, ship.velocity().length(), 0.1);
				near(test, "и не вертится", 0, ship.body().spin().length(), 0.5);
				leave(player);
				ship.remove();
				done(test);
			}
		}));
	}

	/** Планер летит вперёд, а не вниз: мотора нет, держат крылья, а палубу ровно держит штурвал. */
	@GameTest(maxTicks = 4000, skyAccess = true, environment = "dragonfly_cookbook-test:glider")
	public void a_glider_glides(GameTestHelper test) throws AssemblyException {
		ServerLevel level = test.getLevel();
		int high = 30;
		fill(test, 3, high, 0, 3, high, 7, Cookbook.CORK);
		fill(test, 0, high, 2, 2, high, 3, Cookbook.WING);
		fill(test, 4, high, 2, 6, high, 3, Cookbook.WING);
		test.setBlock(2, high, 7, Cookbook.WING);
		test.setBlock(4, high, 7, Cookbook.WING);
		test.setBlock(3, high + 1, 1, Cookbook.HELM);
		Construct glider = Construct.launch(level, at(test, 3, high, 3));
		glider.body().setPinned(true);
		List<ChunkPos> way = wake(test, at(test, 0, 0, -90), at(test, 7, 0, 8));
		Vec3 from = glider.body().center();
		play(test, awake(test, way, t -> {
			if (t == 1) {
				glider.body().setPinned(false);
				glider.body().setVelocity(new Vec3(0, 0, -25));
			} else if (t == 61) {
				Vec3 flown = glider.body().center().subtract(from);
				check(test, flown.z < -60 && flown.y > flown.z / 6, "за три секунды пролетел %.1f, а опустился на %.1f. Без крыльев упал бы на %.0f", -flown.z, -flown.y, FALL * 4.5);
				check(test, glider.turnToWorld(Direction.UP).y > 0.98, "завалился");
				glider.remove();
				done(test);
			}
		}));
	}

	/** Плот вертится, пока на него не поставили гироскоп: тот гасит вращение и возвращает палубу к горизонту, хотя упереться ему не во что. */
	@GameTest(maxTicks = 160, skyAccess = true)
	public void a_gyroscope_levels_the_deck(GameTestHelper test) throws AssemblyException {
		ServerLevel level = test.getLevel();
		fill(test, 2, 3, 2, 4, 3, 4, Blocks.OAK_PLANKS);
		Construct raft = Construct.launch(level, at(test, 3, 3, 3));
		BlockPos place = raft.toYard(at(test, 3, 4, 3));
		raft.body().setGravity(0);
		raft.body().setSpin(new Vec3(90, 0, 0));
		play(test, t -> {
			double up = raft.turnToWorld(Direction.UP).y;
			if (t == 8) {
				check(test, up < 0.9, "без гироскопа плот вертелся бы, а он почти ровный: %.3f", up);
				level.setBlockAndUpdate(place, Cookbook.GYROSCOPE.defaultBlockState());
			} else if (t == 100) {
				near(test, "палуба ровная", 1, up, 0.001);
				near(test, "и не вертится", 0, raft.body().spin().length(), 0.1);
				raft.remove();
				done(test);
			}
		});
	}

	/** Подшипник крутит всё, что на нём держится, но не стену, в которой он стоит. Без сигнала ставит обратно блоками — и так сколько угодно раз. */
	@GameTest(maxTicks = 400, skyAccess = true)
	public void a_bearing_turns_the_mill(GameTestHelper test) {
		BlockPos bearing = at(test, 3, 2, 3), sail = at(test, 3, 3, 3);
		ServerLevel level = test.getLevel();
		fill(test, 2, 2, 2, 4, 2, 4, Blocks.STONE_BRICKS);
		test.setBlock(3, 2, 3, Cookbook.BEARING);
		fill(test, 1, 3, 3, 5, 3, 3, Blocks.OAK_PLANKS);
		test.setBlock(5, 3, 3, Blocks.OAK_LOG);
		int[] turns = {0, 0};
		play(test, t -> {
			int phase = t - turns[1];
			Construct mill = Construct.near(level, test.getBounds()).stream().findFirst().orElse(null);
			if (phase == 2) {
				check(test, mill == null, "крутится без сигнала");
				test.setBlock(3, 1, 3, Blocks.REDSTONE_BLOCK);
			} else if (phase == 45) {
				check(test, mill != null, "не крутится");
				Joint axle = Joint.at(level, bearing).getFirst();
				check(test, Joint.at(level, bearing).size() == 1 && axle.works() && level.getBlockState(bearing).is(Cookbook.BEARING), "подшипник уехал с мельницей");
				test.assertBlockPresent(Blocks.STONE_BRICKS, 2, 2, 3);
				near(test, "оборотов в секунду", 90, mill.body().spin().y, 1);
				near(test, "середина", 0, mill.toWorld(axle.b().pos()).distanceTo(Vec3.atCenterOf(sail)), 0.01);
				test.setBlock(3, 1, 3, Blocks.STONE);
			} else if (phase > 45 && mill == null) {
				check(test, level.getBlockState(sail).is(Blocks.OAK_PLANKS), "над подшипником — %s", level.getBlockState(sail));
				int[] found = {0, 0};
				BlockPos.betweenClosedStream(test.getBounds()).map(level::getBlockState).forEach(state -> {
					found[0] += state.is(Blocks.OAK_PLANKS) ? 1 : 0;
					found[1] += state.is(Blocks.OAK_LOG) ? 1 : 0;
				});
				check(test, found[0] == 4 && found[1] == 1, "вернулось досок %d, брёвен %d", found[0], found[1]);
				turns[1] = t;
				if (++turns[0] == 2) {
					done(test);
				}
			}
		});
	}

	/** Этаж лифта — сила сигнала. Без сигнала он внизу и снова стоит блоками. */
	@GameTest(maxTicks = 400, skyAccess = true)
	public void a_lift_goes_where_it_is_told(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 0, 0, 0, 7, 0, 7, Blocks.STONE);
		test.setBlock(3, 1, 3, Cookbook.LIFT);
		fill(test, 3, 2, 2, 5, 2, 4, Blocks.OAK_PLANKS);
		BlockState plate = Blocks.HEAVY_WEIGHTED_PRESSURE_PLATE.defaultBlockState();
		play(test, t -> {
			Construct cabin = Construct.near(level, test.getBounds().expandTowards(0, 10, 0)).stream().findFirst().orElse(null);
			if (t == 2) {
				test.setBlock(2, 1, 3, plate.setValue(BlockStateProperties.POWER, 4));
			} else if (t == 80) {
				check(test, cabin != null, "лифт стоит");
				near(test, "этаж", 4, Joint.at(level, at(test, 3, 1, 3)).getFirst().position(), 0.01);
				near(test, "высота", at(test, 3, 2, 3).getY() + 4.5, cabin.body().center().y, 0.01);
				test.setBlock(2, 1, 3, plate.setValue(BlockStateProperties.POWER, 9));
			} else if (t == 160) {
				near(test, "этаж", 9, Joint.at(level, at(test, 3, 1, 3)).getFirst().position(), 0.01);
				test.setBlock(2, 1, 3, plate);
			} else if (t > 160 && cabin == null) {
				test.assertBlockPresent(Blocks.OAK_PLANKS, 3, 2, 3);
				test.assertBlockPresent(Blocks.OAK_PLANKS, 5, 2, 4);
				done(test);
			}
		});
	}

	/** Лебёдка поднимает груз до упора, а без сигнала опускает его на землю и замолкает. */
	@GameTest(maxTicks = 300, skyAccess = true)
	public void a_winch_lifts_and_lowers(GameTestHelper test) throws AssemblyException {
		ServerLevel level = test.getLevel();
		fill(test, 0, 0, 0, 7, 0, 7, Blocks.STONE);
		level.setBlockAndUpdate(at(test, 3, 6, 3), facing(Cookbook.WINCH, Direction.DOWN));
		test.setBlock(3, 1, 3, Blocks.IRON_BLOCK);
		Construct crate = Construct.launch(level, at(test, 3, 1, 3));
		Rope rope = Rope.tie(Hook.block(at(test, 3, 6, 3), Direction.DOWN), Hook.block(crate.toYard(at(test, 3, 1, 3)), Direction.UP)).add(level);
		double[] low = {0};
		play(test, t -> {
			if (t == 5) {
				low[0] = crate.body().center().y;
				test.setBlock(3, 7, 3, Blocks.REDSTONE_BLOCK);
			} else if (t == 80) {
				near(test, "верёвки осталось", 1, rope.length(), 0.05);
				near(test, "груз поднят на", 3, crate.body().center().y - low[0], 0.1);
				near(test, "верёвка держит", crate.body().mass() * FALL, rope.tension(), crate.body().mass() * FALL * 0.02);
				test.setBlock(3, 7, 3, Blocks.AIR);
			} else if (t == 200) {
				near(test, "груз на земле", low[0], crate.body().center().y, 0.02);
				check(test, rope.length() < rope.span() + 1.3, "лебёдка всё отпускает: выдано %.2f при %.2f", rope.length(), rope.span());
				done(test);
			}
		});
	}

	/** Магнит подбирает железо, а дуба не замечает. Сняли сигнал — отпустил. */
	@GameTest(maxTicks = 200, skyAccess = true)
	public void a_magnet_takes_iron_and_lets_it_go(GameTestHelper test) throws AssemblyException {
		ServerLevel level = test.getLevel();
		fill(test, 0, 0, 0, 7, 0, 7, Blocks.STONE);
		List<Construct> crates = new ArrayList<>();
		for (int x : new int[] {2, 5}) {
			level.setBlockAndUpdate(at(test, x, 3, 3), facing(Cookbook.MAGNET, Direction.DOWN));
			test.setBlock(x, 1, 3, x == 2 ? Blocks.IRON_BLOCK : Blocks.OAK_PLANKS);
			crates.add(Construct.launch(level, at(test, x, 1, 3)));
			test.setBlock(x, 4, 3, Blocks.REDSTONE_BLOCK);
		}
		Construct iron = crates.getFirst(), oak = crates.getLast();
		play(test, t -> {
			if (t == 60) {
				near(test, "железо у магнита", at(test, 2, 3, 3).getY() - 0.5, iron.body().center().y, 0.12);
				near(test, "дуб на земле", at(test, 5, 1, 3).getY() + 0.5, oak.body().center().y, 0.02);
				test.setBlock(2, 4, 3, Blocks.AIR);
			} else if (t == 100) {
				near(test, "железо на земле", at(test, 2, 1, 3).getY() + 0.5, iron.body().center().y, 0.02);
				done(test);
			}
		});
	}

	/** Метеорит падает куда целились и взрывается. */
	@GameTest(maxTicks = 4000, skyAccess = true, environment = "dragonfly_cookbook-test:meteor")
	public void a_meteor_hits_its_mark(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		// летит он издалека
		List<ChunkPos> way = wake(test, at(test, -60, 0, -36), at(test, 8, 0, 8));
		fill(test, 1, 1, 1, 6, 2, 6, Blocks.DIRT);
		play(test, awake(test, way, t -> {
			if (t == 1) {
				Construct meteor = Meteor.fall(level, Vec3.atCenterOf(at(test, 3, 2, 3)));
				check(test, meteor.body().mass() > 10_000, "весит %.0f", meteor.body().mass());
			} else if (t < 21) {
				test.assertBlockPresent(Blocks.DIRT, 3, 2, 3);
			} else if (test.getBlockState(new BlockPos(3, 2, 3)).isAir() && test.getBlockState(new BlockPos(3, 1, 3)).isAir()) {
				done(test);
			}
		}));
	}

	/** Змея ползёт головой вперёд, и никуда не сворачивает. */
	@GameTest(maxTicks = 120, skyAccess = true)
	public void a_snake_crawls(GameTestHelper test) throws AssemblyException {
		fill(test, 0, 0, 0, 7, 0, 7, Blocks.STONE);
		List<Construct> snake = Snake.lay(test.getLevel(), Vec3.atCenterOf(at(test, 4, 1, 3)), 5);
		Vec3[] from = {null};
		play(test, t -> {
			Vec3 middle = snake.stream().map(link -> link.body().center()).reduce(Vec3.ZERO, Vec3::add).scale(1.0 / snake.size());
			if (t == 20) {
				from[0] = middle;
			} else if (t == 80) {
				check(test, middle.x - from[0].x > 1.5, "за три секунды проползла %.2f", middle.x - from[0].x);
				near(test, "ушла вбок", 0, middle.z - from[0].z, 0.1);
				done(test);
			}
		});
	}
}
