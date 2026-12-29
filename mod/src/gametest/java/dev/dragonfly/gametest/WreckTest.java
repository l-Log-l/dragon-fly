package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.assemble;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.inYard;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.near;

import dev.dragonfly.api.ConstructEvents;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Attached;
import dev.dragonfly.entity.Figure;
import dev.dragonfly.entity.Ride;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Крушения: блоки ломаются от ударов, а конструкции — на части. */
public class WreckTest {
	/** Эти блоки под защитой: ударам их ломать не разрешено. */
	private static final Block SACRED = Blocks.TINTED_GLASS;
	/** Куски, отвалившиеся от каждой конструкции. */
	private static final Map<UUID, List<ServerConstruct>> PIECES = new HashMap<>();
	/** Все взрывы всех проверок. */
	public static final List<ServerExplosion> BURSTS = new ArrayList<>();

	static {
		ConstructEvents.PARTED.register((whole, piece) -> PIECES.computeIfAbsent(whole.uuid(), id -> new ArrayList<>()).add((ServerConstruct) piece));
		ConstructEvents.PROTECT.register((level, section, protection) -> protection.where(pos -> level.getBlockState(pos).is(SACRED)));
	}

	private static List<ServerConstruct> pieces(ServerConstruct whole) {
		return PIECES.getOrDefault(whole.uuid, List.of());
	}

	private static int count(ServerConstruct construct, Block block) {
		int count = 0;
		for (BlockPos pos : Shipyard.cells(construct)) {
			count += construct.level().getBlockState(pos).is(block) ? 1 : 0;
		}
		return count;
	}

	private static int items(GameTestHelper test, Item item) {
		return test.getLevel().getEntitiesOfClass(ItemEntity.class, test.getBounds().inflate(4), entity -> entity.getItem().is(item)).stream().mapToInt(entity -> entity.getItem().getCount()).sum();
	}

	/** Палку сломали посередине: половины живут отдельно, каждая со своим добром и своими пассажирами, и летят дальше, как летели. */
	@GameTest(maxTicks = 100, skyAccess = true)
	public void a_stick_broken_in_the_middle_is_two(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 0, 3, 3, 2, 4, 3, Blocks.OAK_PLANKS);
		fill(test, 3, 4, 3, 6, 4, 3, Blocks.OAK_PLANKS);
		test.setBlock(5, 5, 3, Blocks.CHEST);
		test.getBlockEntity(new BlockPos(5, 5, 3), BaseContainerBlockEntity.class).setItem(3, new ItemStack(Items.DIAMOND, 7));
		test.setBlock(6, 5, 3, Blocks.TORCH);
		ItemFrame hung = new ItemFrame(level, test.absolutePos(new BlockPos(4, 4, 4)), Direction.SOUTH);
		level.addFreshEntity(hung);
		Mob stays = test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(1.5, 5, 3.5)), leaves = test.spawnWithNoFreeWill(EntityType.CHICKEN, new Vec3(4.5, 5, 3.5));
		ServerConstruct stick = assemble(test, 0, 3, 3, 6, 5, 3);
		BlockPos chest = inYard(test, stick, 5, 5, 3).subtract(stick.zero), torch = chest.east(), end = inYard(test, stick, 0, 4, 3).subtract(stick.zero);
		List<Vec3> path = new ArrayList<>(), other = new ArrayList<>();
		live(test, stick, t -> {
			if (t == 5) {
				ServerConstructs.of(level).launch(stick, new Vec3(0.4, 7, 0.2), new Vec3(0, 0.8, 0));
			}
			ServerConstruct half = pieces(stick).isEmpty() ? stick : pieces(stick).getFirst();
			if (t > 6) {
				// где на самом деле сундук и дальний конец палки
				path.add(half.toWorld(Vec3.atCenterOf(half.zero.offset(chest))));
				other.add(stick.toWorld(Vec3.atCenterOf(stick.zero.offset(end))));
			}
			if (t == 12) {
				level.destroyBlock(inYardNow(stick, chest.offset(-2, -1, 0)), false);
			} else if (t == 15) {
				check(test, pieces(stick).size() == 1, "кусков %d", pieces(stick).size());
				check(test, count(stick, Blocks.OAK_PLANKS) == 6 && count(half, Blocks.OAK_PLANKS) == 3, "досок %d и %d", count(stick, Blocks.OAK_PLANKS), count(half, Blocks.OAK_PLANKS));
				check(test, level.getBlockEntity(half.zero.offset(chest)) instanceof BaseContainerBlockEntity there && there.getItem(3).is(Items.DIAMOND) && there.getItem(3).getCount() == 7, "сундук пуст или пропал");
				check(test, level.getBlockState(half.zero.offset(torch)).is(Blocks.TORCH), "факел остался: %s", level.getBlockState(half.zero.offset(torch)));
				check(test, level.getBlockState(stick.zero.offset(torch)).isAir() && level.getBlockState(stick.zero.offset(chest)).isAir(), "на прежнем месте что-то осталось");
				List<Entity> frames = Attached.on(level, half.cells(), half.box().move(half.zero));
				check(test, frames.size() == 1 && frames.getFirst() instanceof BlockAttachedEntity frame && frame.survives(), "рамок на куске %d", frames.size());
				check(test, items(test, Items.TORCH) + items(test, Items.ITEM_FRAME) + items(test, Items.DIAMOND) + items(test, Items.CHEST) == 0, "что-то выпало");
			} else if (t == 24) {
				check(test, Ride.of(leaves).host() == half.id && Ride.of(stays).host() == stick.id, "курица едет с %d, свинья с %d, а палки — %d и %d", Ride.of(leaves).host(), Ride.of(stays).host(), half.id, stick.id);
				near(test, "курица на куске", 1, Figure.sole(half, leaves).y - half.zero.getY() - half.box().minY, 0.05);
				for (List<Vec3> way : List.of(path, other)) {
					for (int i = 2; i < way.size(); i++) {
						// тяготение и вращение вместе меняют скорость не больше чем на 0,05 блока за тик
						double jerk = way.get(i).subtract(way.get(i - 1)).subtract(way.get(i - 1).subtract(way.get(i - 2))).length();
						check(test, jerk < 0.05, "на тике %d конец палки дёрнулся на %.3f", i + 7, jerk);
					}
				}
				check(test, half.velocity().distanceTo(stick.velocity()) > 1, "концы вращавшейся палки не разлетаются");
				stays.discard();
				leaves.discard();
				test.succeed();
			}
		});
	}

	private static BlockPos inYardNow(ServerConstruct construct, BlockPos cell) {
		return construct.zero.offset(cell);
	}

	/** Мостик держится и на открытой калитке. Убрали её — он распался, хотя лежал и спал. */
	@GameTest(maxTicks = 200)
	public void a_gate_holds_a_bridge(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		Shipyard.floor(test);
		fill(test, 1, 2, 3, 6, 2, 3, Blocks.STONE);
		test.setBlock(4, 2, 3, Blocks.OAK_FENCE_GATE);
		ServerConstruct bridge = assemble(test, 1, 2, 3, 6, 2, 3);
		BlockPos gate = inYard(test, bridge, 4, 2, 3);
		test.startSequence()
				.thenWaitUntil(() -> check(test, bridge.asleep(), "не засыпает"))
				.thenExecute(() -> level.setBlock(gate, level.getBlockState(gate).setValue(FenceGateBlock.OPEN, true), Block.UPDATE_ALL))
				.thenExecuteAfter(6, () -> check(test, pieces(bridge).isEmpty(), "калитку открыли, и мостик распался"))
				.thenExecute(() -> level.setBlock(gate, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL))
				.thenWaitUntil(() -> check(test, pieces(bridge).size() == 1 && count(bridge, Blocks.STONE) == 3 && count(pieces(bridge).getFirst(), Blocks.STONE) == 2, "кусков %d", pieces(bridge).size()))
				.thenSucceed();
	}

	/** Плита рассыпалась под частоколом: столбов больше, чем можно завести за тик, но отдельным станет каждый. */
	@GameTest(maxTicks = 100)
	public void many_pieces_part_in_turn(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		Shipyard.floor(test);
		fill(test, 0, 2, 0, 7, 2, 7, Blocks.OAK_PLANKS);
		for (int i = 0; i < 16; i++) {
			fill(test, i % 4 * 2, 3, i / 4 * 2, i % 4 * 2, 5, i / 4 * 2, Blocks.STONE);
		}
		ServerConstruct fence = assemble(test, 0, 2, 0, 7, 5, 7);
		BlockPos low = inYard(test, fence, 0, 2, 0);
		int[] before = {0};
		live(test, fence, t -> {
			int now = pieces(fence).size();
			check(test, now - before[0] <= 8, "за тик %d отделилось %d", t, now - before[0]);
			before[0] = now;
			if (t == 3) {
				BlockPos.betweenClosed(low, low.offset(7, 0, 7)).forEach(pos -> level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL));
			} else if (t == 12) {
				check(test, pieces(fence).size() == 15, "всего отделилось %d", pieces(fence).size());
				int stone = count(fence, Blocks.STONE);
				for (ServerConstruct piece : pieces(fence)) {
					stone += count(piece, Blocks.STONE);
				}
				check(test, stone == 48 && items(test, Items.COBBLESTONE) == 0, "камня %d, выпало %d", stone, items(test, Items.COBBLESTONE));
				test.succeed();
			}
		});
	}

	/** Железный куб пробивает стекло и вязнет в земле: вещей выпало столько, сколько сломано блоков. */
	@GameTest(maxTicks = 200)
	public void a_falling_block_breaks_what_is_weaker(GameTestHelper test) {
		fill(test, 0, 0, 0, 7, 0, 7, Blocks.OBSIDIAN);
		fill(test, 0, 1, 0, 7, 1, 7, Blocks.DIRT);
		fill(test, 0, 3, 0, 7, 3, 7, Blocks.GLASS);
		fill(test, 3, 5, 3, 4, 6, 4, Blocks.IRON_BLOCK);
		ServerConstruct cube = assemble(test, 3, 5, 3, 4, 6, 4);
		live(test, cube, t -> {
			if (t == 3) {
				ServerConstructs.of(test.getLevel()).launch(cube, new Vec3(0, -8, 0), Vec3.ZERO);
			} else if (t == 60) {
				int glass = 0, dirt = 0;
				for (BlockPos pos : BlockPos.betweenClosed(0, 0, 0, 7, 0, 7)) {
					glass += test.getBlockState(pos.above(3)).isAir() ? 1 : 0;
					dirt += test.getBlockState(pos.above()).isAir() ? 1 : 0;
				}
				check(test, glass >= 4 && glass <= 16, "стекла сломано %d", glass);
				check(test, dirt >= 4 && dirt <= 16, "земли сломано %d", dirt);
				check(test, items(test, Items.DIRT) == dirt, "земли выпало %d из %d", items(test, Items.DIRT), dirt);
				check(test, count(cube, Blocks.IRON_BLOCK) == 8, "железа осталось %d", count(cube, Blocks.IRON_BLOCK));
				near(test, "лежит на обсидиане", test.absolutePos(BlockPos.ZERO).getY() + 1, cube.bounds().minY, 0.05);
				test.getLevel().getEntitiesOfClass(ItemEntity.class, test.getBounds().inflate(4)).forEach(Entity::discard);
				test.succeed();
			}
		});
	}

	/** Высота самого нижнего угла её блоков: углов, которые уже отбиты, здесь нет. */
	private static double lowest(ServerConstruct construct) {
		AABB box = construct.box();
		double low = Double.MAX_VALUE;
		for (BlockPos pos : BlockPos.betweenClosed(construct.zero.offset((int) box.minX, (int) box.minY, (int) box.minZ), construct.zero.offset((int) box.maxX, (int) box.maxY, (int) box.maxZ))) {
			if (!construct.level().getBlockState(pos).isAir()) {
				for (int corner = 0; corner < 8; corner++) {
					low = Math.min(low, construct.toWorld(pos.getX() + (corner & 1), pos.getY() + (corner >> 1 & 1), pos.getZ() + (corner >> 2)).y);
				}
			}
		}
		return low;
	}

	/** Незеритовый куб проламывает камень до самого бедрока и там встаёт. Внутри него не остаётся ни одного блока мира, а бедрок цел. */
	@GameTest(environment = "dragonfly-test:wreck", maxTicks = 300, structure = Shipyard.WIDE, skyAccess = true)
	public void a_netherite_cube_digs_down_to_the_bedrock(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		BlockPos corner = test.absolutePos(BlockPos.ZERO);
		BlockPos deep = corner.atY(level.getMinY()), last = corner.offset(23, 5, 23);
		// под клеткой слой барьеров, а они вечные: на время проверки там до самого бедрока камень
		Map<BlockPos, BlockState> land = new HashMap<>();
		BlockPos.betweenClosed(deep, corner.offset(23, -1, 23)).forEach(pos -> land.put(pos.immutable(), level.getBlockState(pos)));
		int bedrock = (int) land.values().stream().filter(state -> state.is(Blocks.BEDROCK)).count();
		check(test, bedrock >= 24 * 24, "под клеткой нет бедрока");
		land.forEach((pos, state) -> level.setBlock(pos, state.is(Blocks.BEDROCK) ? state : Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS));
		fill(test, 0, 0, 0, 23, 5, 23, Blocks.STONE);
		fill(test, 6, 9, 6, 16, 19, 16, Blocks.NETHERITE_BLOCK);
		ServerConstruct cube = assemble(test, 6, 9, 6, 16, 19, 16);
		live(test, cube, t -> {
			if (t == 3) {
				ServerConstructs.of(level).launch(cube, new Vec3(0, -60, 0), new Vec3(1.5, 0, 0.9));
			} else if (t > 10) {
				int inside = 0;
				for (BlockPos pos : BlockPos.betweenClosed(deep, last)) {
					inside += !level.getBlockState(pos).isAir() && !level.getBlockState(BlockPos.containing(cube.toYard(Vec3.atCenterOf(pos)))).isAir() ? 1 : 0;
				}
				check(test, inside == 0, "на тике %d внутри куба %d блоков мира", t, inside);
				if (cube.asleep()) {
					int left = (int) BlockPos.betweenClosedStream(deep, last).filter(pos -> level.getBlockState(pos).is(Blocks.BEDROCK)).count();
					double low = lowest(cube) - level.getMinY();
					System.out.printf(Locale.ROOT, "КУБ: лёг на тике %d, низ на %.3f над дном мира, незерита цело %d из 1331%n", t, low, count(cube, Blocks.NETHERITE_BLOCK));
					check(test, left == bedrock, "бедрока было %d, стало %d", bedrock, left);
					near(test, "лежит на бедроке", 1, low, 0.03);
					land.forEach((pos, state) -> level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS));
					level.getEntitiesOfClass(ItemEntity.class, AABB.encapsulatingFullBlocks(deep, last)).forEach(Entity::discard);
					test.succeed();
				}
			}
		});
	}

	/** Плита рушит пол и сама не цела: ни одна вещь не пропала и не удвоилась, но лежат они стопками, а не россыпью. */
	@GameTest(environment = "dragonfly-test:wreck", maxTicks = 200, structure = Shipyard.WIDE)
	public void a_wreck_leaves_whole_stacks(GameTestHelper test) {
		// вещи собираются по квадратам мира 32×32, и вся плита должна упасть в один
		BlockPos corner = test.absolutePos(BlockPos.ZERO);
		int x = within(corner.getX()), z = within(corner.getZ());
		fill(test, x, 0, z, x + 7, 0, z + 7, Blocks.OBSIDIAN);
		fill(test, x, 1, z, x + 7, 2, z + 7, Blocks.DIRT);
		fill(test, x + 1, 4, z + 1, x + 6, 5, z + 6, Blocks.IRON_BLOCK);
		ServerConstruct slab = assemble(test, x + 1, 4, z + 1, x + 6, 5, z + 6);
		int[] crash = {0};
		live(test, slab, t -> {
			int dirt = 0;
			for (BlockPos pos : BlockPos.betweenClosed(x, 1, z, x + 7, 2, z + 7)) {
				dirt += test.getBlockState(pos).isAir() ? 1 : 0;
			}
			if (t == 3) {
				ServerConstructs.of(test.getLevel()).launch(slab, new Vec3(0, -30, 0), Vec3.ZERO);
			} else if (dirt > 0 && crash[0] == 0) {
				crash[0] = t;
				check(test, dirt > 16 && items(test, Items.DIRT) < dirt, "за тик сломано %d, выпало уже %d", dirt, items(test, Items.DIRT));
			} else if (t == 100) {
				int iron = count(slab, Blocks.IRON_BLOCK) + pieces(slab).stream().mapToInt(piece -> count(piece, Blocks.IRON_BLOCK)).sum();
				check(test, items(test, Items.DIRT) == dirt, "земли выпало %d из %d", items(test, Items.DIRT), dirt);
				check(test, iron + items(test, Items.IRON_BLOCK) == 72, "железа осталось %d, выпало %d", iron, items(test, Items.IRON_BLOCK));
				List<ItemEntity> lying = test.getLevel().getEntitiesOfClass(ItemEntity.class, test.getBounds().inflate(4));
				check(test, lying.size() <= 12, "земли сломано %d, железа %d, а лежит %d стопок", dirt, 72 - iron, lying.size());
				lying.forEach(Entity::discard);
				test.succeed();
			}
		});
	}

	/** С какого места площадки восемь блоков подряд лежат в одном квадрате. */
	private static int within(int from) {
		int left = 32 - Math.floorMod(from, 32);
		return left >= 8 ? 0 : left;
	}

	/** Блоки под защитой чужого мода целы, а куб лежит на них. И не важно, что поставили их, когда он уже висел рядом. */
	@GameTest(maxTicks = 200)
	public void a_protected_block_stands(GameTestHelper test) {
		fill(test, 0, 0, 0, 7, 0, 7, Blocks.OBSIDIAN);
		fill(test, 0, 4, 0, 1, 5, 1, Blocks.IRON_BLOCK);
		ServerConstruct cube = assemble(test, 0, 4, 0, 1, 5, 1);
		cube.body().setPinned(true);
		live(test, cube, t -> {
			if (t == 5) {
				fill(test, 0, 1, 0, 2, 1, 2, SACRED);
			} else if (t == 7) {
				cube.body().setPinned(false);
				ServerConstructs.of(test.getLevel()).launch(cube, new Vec3(0, -8, 0), Vec3.ZERO);
			} else if (t == 100) {
				for (BlockPos pos : BlockPos.betweenClosed(0, 1, 0, 2, 1, 2)) {
					test.assertBlockPresent(SACRED, pos);
				}
				near(test, "куб лежит на защищённом", test.absolutePos(BlockPos.ZERO).getY() + 2, cube.bounds().minY, 0.05);
				test.succeed();
			}
		});
	}

	/** Динамит от удара взрывается сразу, как любой взорванный блок игры, а не горит ещё четыре секунды. */
	@GameTest(maxTicks = 100)
	public void tnt_bursts_at_once(GameTestHelper test) {
		charge(test, 3, 3, 4, 1);
	}

	/** Куб 3×3×3 — один взрыв, а не двадцать семь: силы у него как у стольких же зарядов вместе. Достаёт он на 24 блока, поэтому соседей у этой проверки нет. */
	@GameTest(environment = "dragonfly-test:blast", maxTicks = 100)
	public void a_charge_bursts_as_one(GameTestHelper test) {
		charge(test, 3, 5, 12, 1);
	}

	/** Роняет железо на заряд и ждёт взрыва. */
	private static void charge(GameTestHelper test, int low, int high, float power, int bursts) {
		fill(test, 0, 0, 0, 7, 0, 7, Blocks.OBSIDIAN);
		fill(test, low, 1, low, high, high - low + 1, high, Blocks.TNT);
		test.setBlock(low, 6, low, Blocks.IRON_BLOCK);
		ServerConstruct iron = assemble(test, low, 6, low, low, 6, low);
		Vec3 middle = new Vec3(low + high + 1, high - low + 3, low + high + 1).scale(0.5);
		int[] hit = {0};
		live(test, iron, t -> {
			List<ServerExplosion> here = BURSTS.stream().filter(one -> one.level() == test.getLevel() && test.getBounds().contains(one.center())).toList();
			check(test, test.getLevel().getEntitiesOfClass(PrimedTnt.class, test.getBounds()).isEmpty(), "динамит горит, а не взорвался, тик %d", t);
			if (t == 3) {
				ServerConstructs.of(test.getLevel()).launch(iron, new Vec3(0, -20, 0), Vec3.ZERO);
			} else if (hit[0] == 0 && !here.isEmpty()) {
				hit[0] = t;
				check(test, count(test, Blocks.TNT) == 0, "взрыв уже был, а динамит стоит: %d", count(test, Blocks.TNT));
				check(test, here.getFirst().getDirectSourceEntity() instanceof PrimedTnt, "игра не узнает, что взорвался динамит");
			} else if (hit[0] > 0 && t == hit[0] + 20) {
				check(test, here.size() == bursts, "взрывов %d", here.size());
				near(test, "сила", power, here.getFirst().radius(), 1e-3);
				near(test, "до середины заряда", 0, here.getFirst().center().distanceTo(test.absoluteVec(middle)), 1e-3);
				test.succeed();
			}
			check(test, t < 90, "взрыва не было");
		});
	}

	private static int count(GameTestHelper test, Block block) {
		return Shipyard.find(test, block).size();
	}

	/** Правило игры не велит динамиту взрываться: разбитый ударом, он выпадает вещью, как всякий блок. */
	@GameTest(environment = "dragonfly-test:damp", maxTicks = 100)
	public void tnt_that_may_not_burst_drops(GameTestHelper test) {
		fill(test, 0, 0, 0, 7, 0, 7, Blocks.OBSIDIAN);
		test.setBlock(3, 1, 3, Blocks.TNT);
		test.setBlock(3, 4, 3, Blocks.IRON_BLOCK);
		ServerConstruct iron = assemble(test, 3, 4, 3, 3, 4, 3);
		live(test, iron, t -> {
			if (t == 3) {
				ServerConstructs.of(test.getLevel()).launch(iron, new Vec3(0, -20, 0), Vec3.ZERO);
			} else if (t == 60) {
				check(test, count(test, Blocks.TNT) == 0 && items(test, Items.TNT) == 1, "динамита стоит %d, выпало %d", count(test, Blocks.TNT), items(test, Items.TNT));
				check(test, BURSTS.stream().noneMatch(one -> one.level() == test.getLevel() && test.getBounds().contains(one.center())), "а он взорвался");
				test.succeed();
			}
		});
	}
}
