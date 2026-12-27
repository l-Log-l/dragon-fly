package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.assemble;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.column;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.inYard;
import static dev.dragonfly.gametest.Shipyard.launch;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.near;
import static dev.dragonfly.gametest.Shipyard.open;
import static dev.dragonfly.gametest.Shipyard.scrap;
import static dev.dragonfly.gametest.Shipyard.steer;

import com.mojang.datafixers.util.Pair;
import dev.dragonfly.construct.Burst;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.construct.Shore;
import dev.dragonfly.gametest.mixin.ServerExplosionAccessor;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathfindingContext;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Поиски, которые моды вроде Lithium ведут своим путём, мимо общего входа игры: взрыв, луч, воронка, кровать, дорога. Корабль должен
 * найтись в каждом, поэтому проверки эти гоняют и с Lithium, и без него.
 */
public class DetourTest {
	private static final int SEEDS = 24;

	private static ServerExplosion charge(ServerLevel level, Vec3 at, float radius) {
		return new ServerExplosion(level, null, null, null, at, radius, false, Explosion.BlockInteraction.DESTROY);
	}

	/** Что из этого — блоки: пустые клетки Lithium в счёт не берёт. */
	private static Set<BlockPos> solid(ServerLevel level, List<BlockPos> broken) {
		Set<BlockPos> blocks = new HashSet<>();
		broken.stream().filter(pos -> !level.getBlockState(pos).isAir()).forEach(blocks::add);
		return blocks;
	}

	private static void shift(ServerConstruct ship, double x, double y, double z) {
		Frame at = ship.frame();
		ServerConstructs.of(ship.level()).orders().place(ship.id, new Frame(at.x + x, at.y + y, at.z + z, at.turn()).pose());
	}

	/** Корабль, до которого лучи не достают, в мире ничего не меняет: сломано будет ровно то же, что и без него. */
	@GameTest(structure = WIDE, maxTicks = 60)
	public void a_ship_nearby_does_not_bend_a_blast(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		BlockState[] kinds = Stream.of(Blocks.DIRT, Blocks.STONE, Blocks.GLASS, Blocks.OAK_PLANKS, Blocks.AIR, Blocks.OAK_LEAVES, Blocks.TORCH, Blocks.AIR, Blocks.OBSIDIAN, Blocks.COBWEB)
				.map(Block::defaultBlockState).toArray(BlockState[]::new);
		// опала бы между двумя взрывами
		kinds[5] = kinds[5].setValue(LeavesBlock.PERSISTENT, true);
		RandomSource random = RandomSource.create(7);
		for (BlockPos pos : BlockPos.betweenClosed(3, 1, 3, 13, 10, 13)) {
			level.setBlock(test.absolutePos(pos), kinds[random.nextInt(kinds.length)], Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
		}
		test.setBlock(15, 13, 15, Blocks.OAK_PLANKS);
		ServerConstruct ship = launch(test, 15, 13, 15);
		Vec3 at = test.absoluteVec(new Vec3(8.3, 5.7, 8.1));
		List<Set<BlockPos>> beside = new ArrayList<>();
		live(test, ship, t -> {
			steer(test, ship, Vec3.ZERO, Vec3.ZERO);
			if (t != 5) {
				return;
			}
			for (int seed = 0; seed < SEEDS; seed++) {
				level.random.setSeed(seed);
				List<BlockPos> broken = Burst.broken(charge(level, at, 4), level, false, new ExplosionDamageCalculator());
				check(test, broken != null, "проверка пуста: корабль далеко, и лучи пустила сама игра");
				check(test, broken.size() == new HashSet<>(broken).size(), "клетка сломана дважды");
				beside.add(solid(level, broken));
			}
			scrap(ship);
			test.runAfterDelay(5, () -> {
				check(test, Constructs.of(level).near(new AABB(at, at).inflate(9)).isEmpty(), "корабль ещё здесь");
				int most = 0;
				for (int seed = 0; seed < SEEDS; seed++) {
					level.random.setSeed(seed);
					Set<BlockPos> alone = solid(level, ((ServerExplosionAccessor) charge(level, at, 4)).dragonfly$rays());
					check(test, alone.equals(beside.get(seed)), "взрыв %d: рядом с кораблём сломано %d блоков, без него %d", seed, beside.get(seed).size(), alone.size());
					most = Math.max(most, alone.size());
				}
				check(test, most > 60, "проверка пуста: сломано только %d", most);
				test.succeed();
			});
		});
	}

	/** Выше потолка мира блоков нет, а корабли бывают, и взрыв ломает их и там. */
	@GameTest(maxTicks = 60)
	public void a_blast_breaks_a_ship_above_the_sky(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 1, 3, 1, 5, 3, 5, Blocks.DIRT);
		ServerConstruct deck = assemble(test, 1, 3, 1, 5, 3, 5);
		live(test, deck, t -> {
			if (t == 3) {
				shift(deck, 0, level.getMaxY() + 20 - deck.frame().y, 0);
			}
			steer(test, deck, Vec3.ZERO, Vec3.ZERO);
			if (t == 10) {
				Vec3 middle = deck.bounds().getCenter();
				check(test, middle.y > level.getMaxY() + 10, "проверка пуста: корабль на высоте %.1f", middle.y);
				int before = find(level, deck, Blocks.DIRT);
				level.explode(null, middle.x, middle.y + 1.2, middle.z, 2, Level.ExplosionInteraction.BLOCK);
				int after = find(level, deck, Blocks.DIRT);
				check(test, before == 25 && after < 20, "земли было %d, осталось %d", before, after);
				level.getEntitiesOfClass(ItemEntity.class, column(test)).forEach(Entity::discard);
				test.succeed();
			}
		});
	}

	private static int find(ServerLevel level, Construct ship, Block block) {
		int found = 0;
		for (BlockPos pos : Shipyard.cells(ship)) {
			found += level.getBlockState(pos).is(block) ? 1 : 0;
		}
		return found;
	}

	/** Борт корабля заслоняет от взрыва не хуже стены. */
	@GameTest(structure = WIDE, maxTicks = 60)
	public void a_hull_shields_from_a_blast(GameTestHelper test) {
		fill(test, 8, 1, 5, 8, 6, 12, Blocks.OAK_PLANKS);
		ServerConstruct wall = launch(test, 8, 1, 5);
		Mob pig = test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(11.5, 1, 8.5));
		live(test, wall, t -> {
			steer(test, wall, Vec3.ZERO, Vec3.ZERO);
			if (t == 5) {
				float behind = ServerExplosion.getSeenPercent(test.absoluteVec(new Vec3(5.5, 1.5, 8.5)), pig), open = ServerExplosion.getSeenPercent(test.absoluteVec(new Vec3(14.5, 1.5, 8.5)), pig);
				check(test, behind == 0 && open > 0.9, "сквозь борт взрыв достаёт на %.2f, а без него на %.2f", behind, open);
				pig.discard();
				test.succeed();
			}
		});
	}

	/** Между двором и миром тридцать миллионов блоков. Луч, который пустили туда мимо общего входа, кончается сразу. */
	@GameTest(maxTicks = 40)
	public void a_ray_out_of_the_yard_goes_nowhere(GameTestHelper test) {
		fill(test, 1, 3, 1, 2, 3, 2, Blocks.OAK_PLANKS);
		ServerConstruct deck = assemble(test, 1, 3, 1, 2, 3, 2);
		int[] passed = {0};
		for (boolean out : new boolean[] {true, false}) {
			Vec3 yard = Vec3.atCenterOf(deck.zero), world = test.absoluteVec(new Vec3(3, 3, 3));
			String end = BlockGetter.traverseBlocks(out ? yard : world, out ? world : yard, passed, (count, pos) -> ++count[0] > 100 ? "ушёл" : null, count -> "мимо");
			check(test, end.equals("мимо") && passed[0] == 0, "луч %s и прошёл клеток %d", end, passed[0]);
		}
		Vec3 near = Vec3.atCenterOf(deck.zero);
		BlockGetter.traverseBlocks(near, near.add(5, 0, 0), passed, (count, pos) -> ++count[0] > 100 ? "ушёл" : null, count -> "мимо");
		check(test, passed[0] == 6, "по самому двору луч прошёл клеток %d вместо 6", passed[0]);
		test.succeed();
	}

	/**
	 * Воронки на берегу давно ждут: одной нечего взять, другой некуда положить. Подошёл корабль с сундуком и бочкой, и обе принялись за
	 * дело. Lithium таких усыпляет, а будит их только сосед в самом мире.
	 */
	@GameTest(structure = WIDE, maxTicks = 300)
	public void waiting_hoppers_meet_a_ship(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		test.setBlock(10, 1, 10, Blocks.BARREL);
		test.setBlock(10, 2, 10, Blocks.HOPPER);
		test.setBlock(10, 2, 14, Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.EAST));
		// балка, под носом у неё сундук, под кормой бочка
		fill(test, 11, 8, 10, 11, 8, 14, Blocks.OAK_PLANKS);
		test.setBlock(10, 8, 10, Blocks.CHEST);
		test.setBlock(11, 7, 14, Blocks.BARREL);
		Container full = (Container) level.getBlockEntity(test.absolutePos(new BlockPos(10, 8, 10))), laden = (Container) level.getBlockEntity(test.absolutePos(new BlockPos(10, 2, 14)));
		full.setItem(0, new ItemStack(Items.DIAMOND, 5));
		laden.setItem(0, new ItemStack(Items.EMERALD, 5));
		ServerConstruct ship = launch(test, 11, 8, 12);
		BlockPos barrel = inYard(test, ship, 11, 7, 14), ashore = test.absolutePos(new BlockPos(10, 1, 10));
		live(test, ship, t -> {
			if (t == 60) {
				shift(ship, 0, -5, 0);
			}
			steer(test, ship, Vec3.ZERO, Vec3.ZERO);
			int diamonds = ((Container) level.getBlockEntity(ashore)).countItem(Items.DIAMOND), emeralds = ((Container) level.getBlockEntity(barrel)).countItem(Items.EMERALD);
			check(test, t >= 60 || diamonds + emeralds == 0, "проверка пуста: груз ушёл раньше корабля");
			if (diamonds == 5 && emeralds == 5) {
				check(test, t < 60 + 8 * 8, "погрузка шла %d тиков", t - 60);
				test.succeed();
			}
			check(test, t < 200, "на берегу алмазов %d из 5, на корабле изумрудов %d из 5", diamonds, emeralds);
		});
	}

	/** Костёр на соседнем корабле жжёт не слабее, чем на берегу, а береговой достанет и до палубы: дорогу рядом с ними моб обойдёт. */
	@GameTest(structure = WIDE, maxTicks = 60)
	public void a_path_minds_the_fire_next_door(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 2, 0, 2, 20, 0, 20, Blocks.STONE);
		fill(test, 8, 1, 6, 8, 1, 12, Blocks.OAK_PLANKS);
		test.setBlock(8, 2, 6, Blocks.CAMPFIRE);
		ServerConstruct ship = launch(test, 8, 1, 9);
		test.setBlock(7, 2, 12, Blocks.MAGMA_BLOCK);
		test.setBlock(7, 1, 12, Blocks.STONE);
		Mob pig = test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(15.5, 1, 15.5));
		live(test, ship, t -> {
			steer(test, ship, Vec3.ZERO, Vec3.ZERO);
			if (t != 5) {
				return;
			}
			BlockPos low = test.absolutePos(new BlockPos(3, 0, 3)), high = test.absolutePos(new BlockPos(18, 5, 18));
			kinds(test, level, null, low, high, pig, test.absolutePos(new BlockPos(9, 1, 6)), PathType.DANGER_FIRE, "на земле у корабля с огнём");
			kinds(test, level, null, low, high, pig, test.absolutePos(new BlockPos(12, 1, 6)), PathType.WALKABLE, "на земле вдали от огня");
			BlockPos middle = inYard(test, ship, 8, 2, 9);
			kinds(test, level, ship, middle.offset(-6, -3, -6), middle.offset(6, 3, 6), pig, inYard(test, ship, 8, 2, 11), PathType.DANGER_FIRE, "на палубе у огня на берегу");
			kinds(test, level, ship, middle.offset(-6, -3, -6), middle.offset(6, 3, 6), pig, middle, PathType.WALKABLE, "на палубе вдали от огня");
			pig.discard();
			test.succeed();
		});
	}

	private static void kinds(GameTestHelper test, ServerLevel level, Construct deck, BlockPos low, BlockPos high, Mob mob, BlockPos cell, PathType expected, String where) {
		try (Shore shore = Shore.open(level, deck, false, low, high)) {
			check(test, shore != null, "проверка пуста: кораблей рядом нет");
			PathType kind = WalkNodeEvaluator.getPathTypeStatic(new PathfindingContext(shore, mob), cell.mutable());
			check(test, kind == expected, "%s клетка — %s, а должна быть %s", where, kind, expected);
		}
	}

	/** Каким бы поиском ни искали, место работы и портал на корабле находятся: у игры их восемь, и Lithium почти каждый ведёт сам. */
	@GameTest(structure = WIDE, maxTicks = 60)
	public void every_search_finds_what_is_aboard(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 4, 5, 4, 7, 9, 4, Blocks.OBSIDIAN);
		fill(test, 5, 6, 4, 6, 8, 4, Blocks.AIR);
		test.setBlock(4, 5, 5, Blocks.COMPOSTER);
		ServerConstruct ship = launch(test, 4, 5, 4);
		live(test, ship, t -> {
			if (t == 2) {
				// зажечь портал можно и на самом корабле
				for (BlockPos pos : BlockPos.betweenClosed(inYard(test, ship, 5, 6, 4), inYard(test, ship, 6, 8, 4))) {
					level.setBlock(pos, Blocks.NETHER_PORTAL.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
				}
			}
			steer(test, ship, t < 3 ? Vec3.ZERO : new Vec3(1, 0, 0), t < 3 ? Vec3.ZERO : new Vec3(0, 0.6, 0));
			if (t != 20) {
				return;
			}
			BlockPos composter = null, portal = null;
			for (BlockPos pos : Shipyard.cells(ship)) {
				composter = level.getBlockState(pos).is(Blocks.COMPOSTER) ? pos.immutable() : composter;
				portal = level.getBlockState(pos).is(Blocks.NETHER_PORTAL) && (portal == null || pos.getY() < portal.getY()) ? pos.immutable() : portal;
			}
			check(test, composter != null && portal != null, "проверка пуста: компостер %s, портал %s", composter, portal);
			PoiManager places = level.getPoiManager();
			BlockPos center = BlockPos.containing(ship.toWorld(Vec3.atCenterOf(composter)).add(3, 1, -2)), far = center.offset(60, 0, 0);
			Predicate<Holder<PoiType>> farmer = type -> type.is(PoiTypes.FARMER);
			PoiManager.Occupancy any = PoiManager.Occupancy.ANY;
			near(test, "сколько мест вокруг", 1, places.getCountInRange(farmer, center, 16, any), 0);
			near(test, "сколько мест вдали", 0, places.getCountInRange(farmer, far, 16, any), 0);
			found(test, "getInRange", composter, places.getInRange(farmer, center, 16, any).map(one -> one.getPos()).findFirst());
			found(test, "find", composter, places.find(farmer, pos -> true, center, 16, any));
			found(test, "findClosest", composter, places.findClosest(farmer, center, 16, any));
			found(test, "findClosest с условием", composter, places.findClosest(farmer, pos -> true, center, 16, any));
			check(test, places.findClosest(farmer, pos -> false, center, 16, any).isEmpty(), "findClosest забыл об условии");
			found(test, "findClosestWithType", composter, places.findClosestWithType(farmer, center, 16, any).map(Pair::getSecond));
			found(test, "findAllClosestFirstWithType", composter, places.findAllClosestFirstWithType(farmer, pos -> true, center, 16, any).map(Pair::getSecond).findFirst());
			found(test, "getRandom", composter, places.getRandom(farmer, pos -> true, any, center, 16, level.random));
			found(test, "take", composter, places.take(farmer, (type, pos) -> true, center, 16));
			check(test, places.take(farmer, (type, pos) -> true, center, 16).isEmpty(), "место заняли дважды");
			check(test, places.release(composter), "место не освободилось");
			Optional<BlockPos> gate = level.getPortalForcer().findClosestPortalPosition(center, false, level.getWorldBorder());
			check(test, gate.isPresent() && level.getBlockState(gate.get()).is(Blocks.NETHER_PORTAL) && Constructs.at(level, gate.get()) == ship, "портал нашёлся в %s", gate);
			test.succeed();
		});
	}

	private static void found(GameTestHelper test, String search, BlockPos expected, Optional<BlockPos> found) {
		check(test, found.isPresent() && found.get().equals(expected), "%s нашёл %s вместо %s", search, found, expected);
	}
}
