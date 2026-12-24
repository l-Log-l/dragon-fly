package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.adopt;
import static dev.dragonfly.gametest.Shipyard.assemble;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.find;
import static dev.dragonfly.gametest.Shipyard.floor;
import static dev.dragonfly.gametest.Shipyard.guest;
import static dev.dragonfly.gametest.Shipyard.inYard;
import static dev.dragonfly.gametest.Shipyard.leave;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.look;
import static dev.dragonfly.gametest.Shipyard.near;
import static dev.dragonfly.gametest.Shipyard.open;
import static dev.dragonfly.gametest.Shipyard.put;
import static dev.dragonfly.gametest.Shipyard.steer;

import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.construct.Assembly;
import dev.dragonfly.construct.Patch;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.construct.Sight;
import dev.dragonfly.content.Contents;
import dev.dragonfly.content.Corners;
import dev.dragonfly.content.GlueItem;
import dev.dragonfly.content.LaunchBlock;
import dev.dragonfly.yard.Yard;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Клей и сборочный стапель: собирается ровно то, что склеено, и клей никуда не теряется. Сервер, без окна. */
public class GlueTest {
	private static ServerConstructs constructs(GameTestHelper test) {
		return ServerConstructs.of(test.getLevel());
	}

	private static void glue(GameTestHelper test, int x1, int y1, int z1, int x2, int y2, int z2) {
		Patch patch = Patch.of(test.absolutePos(new BlockPos(x1, y1, z1)), test.absolutePos(new BlockPos(x2, y2, z2)));
		check(test, constructs(test).glue(patch), "не клеится: %s", patch);
	}

	/** Склеенное в этой клетке, от её угла. */
	private static List<Patch> glued(GameTestHelper test) {
		BlockPos corner = test.absolutePos(BlockPos.ZERO);
		AABB cell = test.getBounds().inflate(1);
		return constructs(test).glue().all().stream().filter(patch -> cell.contains(Vec3.atCenterOf(patch.low())))
				.map(patch -> new Patch(patch.low().subtract(corner), patch.high().subtract(corner))).toList();
	}

	/** Склеенное на этой конструкции, от её нуля. */
	private static List<Patch> glued(ServerConstruct ship) {
		return ServerConstructs.of(ship.level()).glue().all().stream().filter(patch -> ServerConstructs.at(ship.level(), patch.low()) == ship)
				.map(patch -> new Patch(patch.low().subtract(ship.zero), patch.high().subtract(ship.zero))).toList();
	}

	/** Щелчок пустой рукой по этому блоку. */
	private static void click(GameTestHelper test, BlockPos pos, Player player) {
		BlockState state = test.getLevel().getBlockState(pos);
		check(test, state.is(Contents.CRADLE), "здесь не стапель: %s", state);
		state.useWithoutItem(test.getLevel(), player, new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
	}

	private static @Nullable ServerConstruct ship(GameTestHelper test, int x, int y, int z) {
		return constructs(test).near(new AABB(test.absolutePos(new BlockPos(x, y, z))).deflate(0.1)).stream().findFirst().orElse(null);
	}

	/** Щелчком по стапелю собирает корабль из склеенного. */
	private static ServerConstruct launch(GameTestHelper test, ServerPlayer player, int x, int y, int z) {
		click(test, test.absolutePos(new BlockPos(x, y, z)), player);
		ServerConstruct ship = ship(test, x, y, z);
		check(test, ship != null, "стапель ничего не собрал");
		return adopt(test, ship);
	}

	private static BlockPos cradle(ServerConstruct ship) {
		return BlockPos.of(ship.cells().longStream().filter(cell -> ship.level().getBlockState(BlockPos.of(cell)).is(Contents.CRADLE)).findFirst().orElseThrow());
	}

	private static boolean landed(GameTestHelper test, ServerConstruct ship) {
		return constructs(test).get(ship.id) == null;
	}

	/** Едет ровно то, что в областях, связанных со стапелем через грани, даже земля; лишь задетое ребром остаётся. Факел едет с опорой. */
	@GameTest
	public void exactly_the_glued_blocks_go(GameTestHelper test) {
		floor(test);
		ServerPlayer player = guest(test, GameType.CREATIVE);
		fill(test, 1, 1, 1, 6, 1, 6, Blocks.OAK_PLANKS);
		test.setBlock(2, 2, 2, Contents.CRADLE);
		test.setBlock(3, 2, 2, Blocks.TORCH);
		glue(test, 1, 1, 1, 3, 1, 3); // под стапелем
		glue(test, 1, 0, 1, 1, 0, 1); // под ней: камень пола
		glue(test, 4, 1, 4, 5, 1, 5); // только углом
		ServerConstruct ship = launch(test, player, 2, 2, 2);
		check(test, ship.cells().size() == 9 + 1 + 1 + 1, "поехало блоков: %d", ship.cells().size());
		check(test, find(test, Blocks.OAK_PLANKS).size() == 36 - 9, "досок осталось %d", find(test, Blocks.OAK_PLANKS).size());
		test.assertBlockPresent(Blocks.AIR, 1, 0, 1);
		check(test, glued(ship).size() == 2 && glued(test).equals(List.of(new Patch(new BlockPos(4, 1, 4), new BlockPos(5, 1, 5)))), "клей: на корабле %s, в мире %s", glued(ship), glued(test));
		BlockState cradle = test.getLevel().getBlockState(inYard(test, ship, 2, 2, 2));
		check(test, cradle.getValue(LaunchBlock.AFLOAT), "стапель не знает, что собрал корабль: %s", cradle);
		leave(player);
		test.succeed();
	}

	/** Без клея стапель ничего не трогает. */
	@GameTest
	public void without_glue_nothing_happens(GameTestHelper test) {
		floor(test);
		ServerPlayer player = guest(test, GameType.CREATIVE);
		fill(test, 1, 1, 1, 3, 1, 3, Blocks.OAK_PLANKS);
		test.setBlock(2, 2, 2, Contents.CRADLE);
		click(test, test.absolutePos(new BlockPos(2, 2, 2)), player);
		check(test, ship(test, 2, 2, 2) == null, "собралось то, что не склеено");
		test.assertBlockPresent(Contents.CRADLE, 2, 2, 2);
		check(test, !test.getBlockState(new BlockPos(2, 2, 2)).getValue(LaunchBlock.AFLOAT), "стапель думает, что собрал");
		leave(player);
		test.succeed();
	}

	/** Рычаг у стапеля собирает корабль; повернувшись на четверть, он садится, и клей поворачивается вместе с ним. Второй раз соберётся то же самое. */
	@GameTest(structure = WIDE, maxTicks = 300)
	public void glue_goes_there_and_back(GameTestHelper test) {
		open(test);
		ServerPlayer player = guest(test, GameType.CREATIVE);
		put(player, test.absoluteVec(new Vec3(3, 1, 3)));
		fill(test, 9, 4, 11, 14, 4, 12, Blocks.OAK_PLANKS);
		test.setBlock(9, 5, 11, Contents.CRADLE);
		test.setBlock(14, 5, 12, Blocks.GOLD_BLOCK);
		glue(test, 9, 4, 11, 14, 4, 12);
		glue(test, 14, 5, 12, 14, 5, 12);
		glue(test, 9, 6, 11, 9, 7, 11); // над стапелем пусто, но приклеено и это
		test.setBlock(9, 5, 10, Blocks.REDSTONE_BLOCK);
		ServerConstruct[] ship = {null, null};
		int[] tick = {0}, asked = {0};
		test.onEachTick(() -> {
			int t = ++tick[0];
			if (t == 3) {
				ship[0] = ship(test, 9, 5, 11);
				check(test, ship[0] != null, "стапель не услышал редстоуна");
				adopt(test, ship[0]);
				check(test, ship[0].cells().size() == 14, "поехало блоков: %d", ship[0].cells().size());
				test.assertBlockPresent(Blocks.REDSTONE_BLOCK, 9, 5, 10);
				check(test, glued(ship[0]).size() == 3 && glued(test).isEmpty(), "клей: на корабле %s, в мире %s", glued(ship[0]), glued(test));
				test.setBlock(9, 5, 10, Blocks.AIR);
			} else if (ship[0] != null && ship[1] == null && asked[0] == 0) {
				double turned = Math.toDegrees(2 * Math.acos(Math.min(1, Math.abs(ship[0].frame().turn().w()))));
				steer(test, ship[0], Vec3.ZERO, new Vec3(0, turned < 85 ? 1.5 : 0, 0));
				if (turned >= 85 && ship[0].spin().length() < 0.1) {
					click(test, cradle(ship[0]), player);
					asked[0] = t;
				}
			} else if (asked[0] != 0 && ship[1] == null && landed(test, ship[0])) {
				BlockPos cradle = find(test, Contents.CRADLE).getFirst(), gold = find(test, Blocks.GOLD_BLOCK).getFirst();
				check(test, Math.abs(cradle.getZ() - gold.getZ()) == 5 && Math.abs(cradle.getX() - gold.getX()) == 1, "не повернулся: стапель %s, золото %s", cradle, gold);
				check(test, !test.getBlockState(cradle).getValue(LaunchBlock.AFLOAT), "стапель думает, что ещё плывёт");
				List<Patch> now = glued(test);
				check(test, now.contains(new Patch(gold, gold)) && now.stream().anyMatch(patch -> patch.size().equals(new BlockPos(2, 1, 6)))
						&& now.contains(new Patch(cradle.above(), cradle.above(2))), "клей после посадки: %s", now);
				click(test, test.absolutePos(cradle), player);
				ship[1] = ship(test, cradle.getX(), cradle.getY(), cradle.getZ());
				check(test, ship[1] != null && ship[1].cells().size() == 14, "второй раз собралось не то");
				adopt(test, ship[1]);
				leave(player);
				test.succeed();
			}
		});
	}

	/** Пока идёт волна, корабль стоит, где собран, а потом падает. Посадка тоже ждёт волну, и её ещё можно отменить. */
	@GameTest(structure = WIDE, maxTicks = 200)
	public void a_ship_waits_for_its_wave(GameTestHelper test) {
		open(test);
		ServerPlayer player = guest(test, GameType.CREATIVE);
		fill(test, 9, 5, 9, 12, 5, 12, Blocks.OAK_PLANKS);
		fill(test, 9, 0, 9, 12, 0, 12, Blocks.STONE);
		test.setBlock(9, 6, 9, Contents.CRADLE);
		glue(test, 9, 5, 9, 12, 5, 12);
		ServerConstruct ship = launch(test, player, 9, 6, 9);
		double high = ship.bounds().minY;
		int[] fell = {0}, asked = {0}, let = {0};
		live(test, ship, t -> {
			double down = high - ship.bounds().minY;
			if (fell[0] == 0) {
				check(test, t > 15 || down == 0, "сорвался на тике %d", t);
				check(test, t < 35, "так и висит");
				fell[0] = down > 0 ? t : 0;
			} else if (asked[0] == 0 && t > fell[0] + 30) {
				near(test, "лежит на полу", 4, down, 0.05);
				click(test, cradle(ship), player);
				asked[0] = t;
			} else if (asked[0] != 0 && let[0] == 0 && t == asked[0] + 8) {
				check(test, !landed(test, ship), "сел, не дождавшись волны");
				click(test, cradle(ship), player);
				check(test, !constructs(test).landing(ship), "посадка не отменилась");
				let[0] = t;
			} else if (let[0] != 0 && t == let[0] + 40) {
				check(test, !landed(test, ship), "сел, хотя посадку отменили");
				click(test, cradle(ship), player);
			} else if (let[0] != 0 && t > let[0] + 40 && landed(test, ship)) {
				check(test, t > let[0] + 50, "сел, не дождавшись волны");
				check(test, find(test, Blocks.OAK_PLANKS).size() == 16, "досок %d", find(test, Blocks.OAK_PLANKS).size());
				leave(player);
				test.succeed();
			}
		});
	}

	/** Стапель со шлюпкой на палубе чужого корабля отделяет её от него, а в другой раз уже сажает. */
	@GameTest(structure = WIDE, maxTicks = 200)
	public void a_boat_leaves_the_deck(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		ServerPlayer player = guest(test, GameType.CREATIVE);
		fill(test, 6, 0, 6, 16, 0, 16, Blocks.STONE);
		fill(test, 7, 1, 7, 15, 1, 15, Blocks.OAK_PLANKS);
		fill(test, 9, 2, 9, 11, 2, 12, Blocks.SPRUCE_PLANKS);
		test.setBlock(10, 3, 10, Contents.CRADLE);
		glue(test, 9, 2, 9, 11, 2, 12);
		ServerConstruct ship = assemble(test, 7, 1, 7, 15, 3, 15);
		check(test, ship.cells().size() == 81 + 12 + 1 && glued(ship).size() == 1, "собралось %d, клей %s", ship.cells().size(), glued(ship));
		check(test, !level.getBlockState(cradle(ship)).getValue(LaunchBlock.AFLOAT), "стапель присвоил чужой корабль");
		ServerConstruct[] boat = {null};
		live(test, ship, t -> {
			if (t == 5) {
				click(test, cradle(ship), player);
				boat[0] = constructs(test).all().stream().filter(one -> one != ship && one.bounds().intersects(test.getBounds())).findFirst().orElse(null);
				check(test, boat[0] != null && boat[0].cells().size() == 13 && ship.cells().size() == 81, "шлюпка не отделилась");
				check(test, glued(boat[0]).size() == 1 && glued(ship).isEmpty(), "клей: на шлюпке %s, на корабле %s", glued(boat[0]), glued(ship));
				check(test, level.getBlockState(cradle(boat[0])).getValue(LaunchBlock.AFLOAT), "стапель шлюпки не знает, что собрал её");
			} else if (t == 30) {
				click(test, cradle(boat[0]), player);
				check(test, constructs(test).landing(boat[0]) && !constructs(test).landing(ship), "села не шлюпка");
				leave(player);
				test.succeed();
			}
		});
	}

	/** Склеено всё, что есть на корабле, — тогда и отделять нечего: стапель его сажает, даже если собрал его кто-то другой. */
	@GameTest(maxTicks = 60)
	public void a_wholly_glued_ship_just_lands(GameTestHelper test) {
		floor(test);
		ServerPlayer player = guest(test, GameType.CREATIVE);
		fill(test, 2, 1, 2, 5, 1, 5, Blocks.OAK_PLANKS);
		test.setBlock(3, 2, 3, Contents.CRADLE);
		glue(test, 2, 1, 2, 5, 2, 5);
		ServerConstruct ship = assemble(test, 2, 1, 2, 5, 2, 5);
		live(test, ship, t -> {
			if (t == 5) {
				click(test, cradle(ship), player);
				check(test, constructs(test).landing(ship), "не садится");
			} else if (t > 5 && landed(test, ship)) {
				check(test, glued(test).equals(List.of(new Patch(new BlockPos(2, 1, 2), new BlockPos(5, 2, 5)))), "клей: %s", glued(test));
				leave(player);
				test.succeed();
			}
		});
	}

	/** Корабль раскололся посередине — у каждой половины остаётся клей вокруг её блоков. */
	@GameTest(structure = WIDE, maxTicks = 60)
	public void halves_share_the_glue(GameTestHelper test) {
		open(test);
		fill(test, 6, 0, 9, 17, 0, 13, Blocks.STONE);
		fill(test, 7, 1, 10, 16, 1, 12, Blocks.OAK_PLANKS);
		glue(test, 7, 1, 10, 16, 1, 12);
		ServerConstruct ship = assemble(test, 7, 1, 10, 16, 1, 12);
		live(test, ship, t -> {
			if (t == 3) {
				for (int z = 10; z <= 12; z++) {
					test.getLevel().removeBlock(inYard(test, ship, 11, 1, z), false);
				}
			}
			ServerConstruct piece = constructs(test).all().stream().filter(one -> one != ship && one.bounds().intersects(test.getBounds())).findFirst().orElse(null);
			if (piece != null) {
				check(test, glued(piece).stream().anyMatch(patch -> patch.volume() == piece.cells().size()), "клей куска: %s", glued(piece));
				check(test, !glued(ship).isEmpty(), "целому клея не осталось");
				test.succeed();
			}
		});
	}

	/** Клеем обводят сундук, а не открывают; второй щелчок клеит, крадучись — вся постройка разом, удар снимает. Чужой клей издалека не снять. */
	@GameTest(structure = WIDE)
	public void a_player_glues_and_tears(GameTestHelper test) {
		fill(test, 6, 0, 6, 17, 0, 17, Blocks.STONE);
		fill(test, 10, 1, 10, 13, 1, 10, Blocks.OAK_PLANKS);
		test.setBlock(10, 2, 10, Blocks.CHEST);
		ServerLevel level = test.getLevel();
		ServerPlayer player = guest(test, GameType.CREATIVE);
		put(player, test.absoluteVec(new Vec3(12, 1, 13)));
		player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Contents.GLUE));
		use(player, test.absoluteVec(new Vec3(10.5, 2.5, 10.9)));
		check(test, player.containerMenu == player.inventoryMenu, "сундук открылся");
		check(test, Corners.of(player.getMainHandItem(), level) != null && glued(test).isEmpty(), "первый угол не отмечен");
		use(player, test.absoluteVec(new Vec3(13.5, 1.5, 11)));
		Patch both = new Patch(new BlockPos(10, 1, 10), new BlockPos(13, 2, 10));
		check(test, glued(test).equals(List.of(both)) && Corners.of(player.getMainHandItem(), level) == null, "склеено: %s", glued(test));
		// крадучись: сперва отметил угол и забыл его, потом обхватил всю постройку — а она уже склеена
		use(player, test.absoluteVec(new Vec3(12.5, 1.5, 11)));
		player.setShiftKeyDown(true);
		use(player, test.absoluteVec(new Vec3(12.5, 1.5, 11)));
		check(test, Corners.of(player.getMainHandItem(), level) == null && glued(test).size() == 1, "угол не забыт");
		use(player, test.absoluteVec(new Vec3(12.5, 1.5, 11)));
		check(test, glued(test).equals(List.of(both)), "склеено дважды: %s", glued(test));
		player.setShiftKeyDown(false);
		Patch real = Patch.of(test.absolutePos(both.low()), test.absolutePos(both.high()));
		put(player, test.absoluteVec(new Vec3(12, 1, 13)).add(100, 0, 0));
		GlueItem.tear(player, real);
		check(test, glued(test).size() == 1, "клей снят за сто блоков");
		put(player, test.absoluteVec(new Vec3(12, 1, 13)));
		player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
		GlueItem.tear(player, real);
		check(test, glued(test).size() == 1, "клей снят пустой рукой");
		player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Contents.GLUE));
		GlueItem.tear(player, real);
		check(test, glued(test).isEmpty(), "клей не снимается: %s", glued(test));
		leave(player);
		test.succeed();
	}

	private static void use(ServerPlayer player, Vec3 at) {
		player.connection.handleUseItemOn(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, Sight.inYard(player.level(), look(player, at)), 1));
	}

	/** Коробка в полмира сервер не подвесит: ответ — сразу, и ни одного чанка ради неё не загружено. */
	@GameTest
	public void a_huge_box_is_refused_at_once(GameTestHelper test) {
		floor(test);
		BlockPos here = test.absolutePos(new BlockPos(1, 0, 1));
		int chunks = test.getLevel().getChunkSource().getLoadedChunksCount();
		long start = System.nanoTime();
		for (int size : new int[] {500, 2000, 1_000_000}) {
			try {
				Assembly.box(test.getLevel(), here, here.offset(size, 10, size));
				throw test.assertionException("коробка %s блоков собирается", size);
			} catch (AssemblyException refused) {
				// так и надо
			}
		}
		double time = (System.nanoTime() - start) / 1e6;
		check(test, time < 200 && test.getLevel().getChunkSource().getLoadedChunksCount() == chunks, "%.0f мс, чанков стало %d из %d", time,
				test.getLevel().getChunkSource().getLoadedChunksCount(), chunks);
		test.succeed();
	}

	/** Клей снимают и сам стапель без клея на чужом корабле сажает его целиком. */
	@GameTest(maxTicks = 60)
	public void a_bare_cradle_lands_any_ship(GameTestHelper test) {
		floor(test);
		ServerPlayer player = guest(test, GameType.CREATIVE);
		fill(test, 2, 1, 2, 4, 1, 4, Blocks.OAK_PLANKS);
		test.setBlock(3, 2, 3, Contents.CRADLE);
		ServerConstruct ship = assemble(test, 2, 1, 2, 4, 2, 4);
		live(test, ship, t -> {
			if (t == 5) {
				click(test, cradle(ship), player);
				check(test, constructs(test).landing(ship), "не садится");
				leave(player);
				test.succeed();
			}
		});
	}

	/** Конструкции не стало — не стало и клея на ней. */
	@GameTest(maxTicks = 40)
	public void no_ship_no_glue(GameTestHelper test) {
		floor(test);
		fill(test, 2, 3, 2, 3, 3, 3, Blocks.OAK_PLANKS);
		glue(test, 2, 3, 2, 3, 3, 3);
		ServerConstruct ship = assemble(test, 2, 3, 2, 3, 3, 3);
		int plot = ship.plot;
		live(test, ship, t -> {
			if (t == 3) {
				check(test, glued(ship).size() == 1, "клей не поехал");
				ship.cells().forEach(cell -> test.getLevel().setBlock(BlockPos.of(cell), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL));
			}
		});
		test.succeedWhen(() -> {
			check(test, landed(test, ship), "конструкция ещё есть");
			check(test, constructs(test).glue().all().stream().noneMatch(patch -> Yard.plot(patch.low().getX(), patch.low().getZ()) == plot), "клей остался ничьим");
			check(test, glued(test).isEmpty(), "клей вернулся в мир: %s", glued(test));
		});
	}
}
