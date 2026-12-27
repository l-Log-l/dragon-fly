package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.guest;
import static dev.dragonfly.gametest.Shipyard.inYard;
import static dev.dragonfly.gametest.Shipyard.launch;
import static dev.dragonfly.gametest.Shipyard.leave;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.near;
import static dev.dragonfly.gametest.Shipyard.open;
import static dev.dragonfly.gametest.Shipyard.play;
import static dev.dragonfly.gametest.Shipyard.put;
import static dev.dragonfly.gametest.Shipyard.steer;

import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.construct.Sky;
import dev.dragonfly.gametest.mixin.ServerLevelAccessor;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.commands.FillBiomeCommand;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DaylightDetectorBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.LightningRodBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Небо, дождь, снег и молния над кораблями: в каюте как в доме, на палубе как на земле. Сервер, без окна. */
public class SkyTest {
	/** Палуба — на этой высоте от угла теста, каюта — на её западной половине, крыша — на четыре выше. */
	private static final int DECK = 3, ROOF = DECK + 4;

	static {
		// погода окружения наступает сразу, а не за пять секунд, и так же сразу кончается
		ServerTickEvents.START_WORLD_TICK.register(level -> {
			if (level.getServer() instanceof GameTestServer) {
				level.setRainLevel(level.getLevelData().isRaining() ? 1 : 0);
				level.setThunderLevel(level.getLevelData().isThundering() ? 1 : 0);
			}
		});
	}

	/** Палуба 8×7, на ней каюта 4×7 без дверей; одна клетка крыши стеклянная. */
	private static void build(GameTestHelper test) {
		fill(test, 8, DECK, 8, 15, DECK, 14, Blocks.OAK_PLANKS);
		fill(test, 8, DECK + 1, 8, 11, ROOF, 14, Blocks.OAK_PLANKS);
		fill(test, 9, DECK + 1, 9, 10, ROOF - 1, 13, Blocks.AIR);
		test.setBlock(9, ROOF, 9, Blocks.GLASS);
	}

	private static ServerConstruct ship(GameTestHelper test) {
		build(test);
		return launch(test, 8, DECK, 8);
	}

	private static BlockPos world(GameTestHelper test, int x, int y, int z) {
		return test.absolutePos(new BlockPos(x, y, z));
	}

	/** Обратно: место от угла теста. */
	private static BlockPos local(GameTestHelper test, BlockPos world) {
		return world.subtract(test.absolutePos(BlockPos.ZERO));
	}

	private static Mob stand(GameTestHelper test, EntityType<? extends Mob> type, double x, double z) {
		return test.spawnWithNoFreeWill(type, new Vec3(x, DECK + 1.02, z));
	}

	/**
	 * Свет и небо внутри корабля и на палубе остались теми же, какими были у этих блоков, пока они стояли в мире: и своя лампа в каюте, и
	 * чужая на берегу. Зомби на палубе горит.
	 */
	@GameTest(structure = WIDE, environment = "dragonfly-test:noon", skyAccess = true, maxTicks = 500)
	public void a_cabin_hides_the_sky(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		build(test);
		test.setBlock(10, DECK + 1, 13, Blocks.LANTERN);
		test.setBlock(14, DECK + 1, 5, Blocks.GLOWSTONE);
		ServerConstruct[] ship = {null};
		Mob[] zombie = {null, null};
		Map<BlockPos, int[]> before = new LinkedHashMap<>();
		int[] since = {0};
		CompletableFuture<?>[] lit = {lit(level, world(test, 8, DECK, 8))};
		play(test, t -> {
			if (ship[0] == null) {
				if (t < 5 || !lit[0].isDone()) {
					return;
				}
				for (BlockPos pos : BlockPos.betweenClosed(world(test, 8, DECK, 8), world(test, 15, ROOF, 14))) {
					if (level.getBlockState(pos).isAir()) {
						before.put(pos.immutable(), new int[] {level.getBrightness(LightLayer.SKY, pos), level.getBrightness(LightLayer.BLOCK, pos), level.canSeeSky(pos) ? 1 : 0, level.getRawBrightness(pos, 4)});
					}
				}
				ship[0] = launch(test, 8, DECK, 8);
				lit[0] = lit(level, world(test, 8, DECK, 8));
			}
			steer(test, ship[0], Vec3.ZERO, Vec3.ZERO);
			if (since[0] == 0 && lit[0].isDone()) {
				since[0] = t;
				check(test, before.size() > 100 && before.values().stream().anyMatch(was -> was[0] < 12) && before.values().stream().anyMatch(was -> was[0] == 15), "проверка пуста: клеток %d", before.size());
				before.forEach((pos, was) -> {
					BlockPos yard = BlockPos.containing(ship[0].toYard(Vec3.atCenterOf(pos)));
					for (BlockPos at : new BlockPos[] {pos, yard}) {
						int[] now = {level.getBrightness(LightLayer.SKY, at), level.getBrightness(LightLayer.BLOCK, at), level.canSeeSky(at) ? 1 : 0, level.getRawBrightness(at, 4)};
						for (int i = 0; i < 4; i++) {
							check(test, now[i] == was[i], "%s в клетке %s (%s): было %d, стало %d", new String[] {"неба", "ламп", "видно ли небо", "света"}[i], local(test, pos), at == pos ? "мира" : "двора", was[i], now[i]);
						}
					}
				});
				check(test, !level.canSeeSky(world(test, 13, 1, 11)), "сквозь палубу видно небо");
				check(test, level.canSeeSky(world(test, 5, DECK + 1, 11)), "рядом с кораблём неба не видно");
				zombie[0] = stand(test, EntityType.ZOMBIE, 10.5, 11.5);
				zombie[1] = stand(test, EntityType.ZOMBIE, 13.5, 11.5);
			} else if (since[0] > 0) {
				check(test, !zombie[0].isOnFire(), "зомби горит в каюте");
				if (zombie[1].isOnFire() && t > since[0] + 80) {
					zombie[0].discard();
					zombie[1].discard();
					test.succeed();
				}
			}
		});
	}

	/** Когда игра досчитает весь свет, о котором её уже попросили: считает она его в своём потоке, а тики здесь идут без передышки. */
	static CompletableFuture<?> lit(ServerLevel level, BlockPos pos) {
		CompletableFuture<?> lit = level.getChunkSource().getLightEngine().waitForPendingTasks(pos.getX() >> 4, pos.getZ() >> 4);
		level.getChunkSource().getLightEngine().tryScheduleUpdate();
		return lit;
	}

	/** Лампа на палубе освещает и землю рядом: монстры там не появятся. Улетел корабль — увёз и свет. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 200)
	public void ship_lamps_light_the_world(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		fill(test, 8, DECK, 10, 10, DECK, 12, Blocks.OAK_PLANKS);
		test.setBlock(9, DECK + 1, 11, Blocks.LANTERN);
		ServerConstruct[] ship = {null};
		Map<BlockPos, Integer> before = new LinkedHashMap<>();
		BlockPos far = world(test, 9, DECK + 1, 3);
		int[] since = {0};
		CompletableFuture<?>[] lit = {lit(level, far)};
		play(test, t -> {
			if (ship[0] == null) {
				if (t < 5 || !lit[0].isDone()) {
					return;
				}
				check(test, level.getBrightness(LightLayer.BLOCK, far) == 7, "вдали от лампы в мире света %d", level.getBrightness(LightLayer.BLOCK, far));
				for (BlockPos pos : BlockPos.betweenClosed(world(test, 3, DECK, 5), world(test, 15, DECK + 3, 17))) {
					before.put(pos.immutable(), level.getBrightness(LightLayer.BLOCK, pos));
				}
				ship[0] = launch(test, 8, DECK, 10);
				lit[0] = lit(level, far);
			}
			steer(test, ship[0], new Vec3(since[0] > 0 ? 3 : 0, 0, 0), Vec3.ZERO);
			if (since[0] == 0 && lit[0].isDone()) {
				since[0] = t;
				before.forEach((pos, was) -> {
					if (level.getBlockState(pos).isAir() && level.getBlockState(BlockPos.containing(ship[0].toYard(Vec3.atCenterOf(pos)))).isAir()) {
						near(test, "ламп в клетке " + local(test, pos), was, level.getBrightness(LightLayer.BLOCK, pos), 0);
					}
				});
				check(test, level.getBrightness(LightLayer.BLOCK, far) == 7, "вдали от лампы света %d", level.getBrightness(LightLayer.BLOCK, far));
			}
			if (since[0] > 0 && t == since[0] + 40) {
				check(test, level.getBrightness(LightLayer.BLOCK, far) < 4, "лампа улетела, а света %d", level.getBrightness(LightLayer.BLOCK, far));
				test.succeed();
			}
		});
	}

	/** Корабль в пещере: солнца там нет, хотя во дворе над ним пусто. */
	@GameTest(structure = WIDE, environment = "dragonfly-test:noon", skyAccess = true, maxTicks = 200)
	public void there_is_no_sun_in_a_cave(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		fill(test, 0, 7, 0, 23, 7, 23, Blocks.STONE);
		fill(test, 10, 2, 10, 13, 2, 13, Blocks.OAK_PLANKS);
		test.setBlock(11, 3, 11, Blocks.DAYLIGHT_DETECTOR);
		test.setBlock(3, 1, 3, Blocks.STONE);
		ServerConstruct ship = launch(test, 10, 2, 10);
		BlockPos detector = inYard(test, ship, 11, 3, 11);
		live(test, ship, t -> {
			steer(test, ship, Vec3.ZERO, Vec3.ZERO);
			if (t == 60) {
				int world = level.getLightEngine().getLayerListener(LightLayer.SKY).getLightValue(world(test, 11, 3, 11));
				check(test, world > 0 && world < 10, "проверка пуста: в пещере света %d", world);
				check(test, level.getBrightness(LightLayer.SKY, detector) == world, "на корабле неба %d, а вокруг %d", level.getBrightness(LightLayer.SKY, detector), world);
				check(test, level.getMaxLocalRawBrightness(detector) <= world, "на корабле светлее, чем в пещере");
				int power = level.getBlockState(detector).getValue(DaylightDetectorBlock.POWER);
				check(test, power <= world, "датчик дня в пещере показал %d", power);
				check(test, !level.canSeeSky(detector), "из пещеры видно небо");
				test.succeed();
			}
		});
	}

	/** Дождь льёт на палубу и не льёт в каюту: горящая свинья гаснет, грядка мокнет, котёл наполняется — но только под открытым небом. */
	@GameTest(structure = WIDE, environment = "dragonfly-test:rain", skyAccess = true, maxTicks = 200)
	public void rain_falls_on_the_deck_alone(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		build(test);
		test.setBlock(14, DECK + 1, 13, Blocks.CAULDRON);
		test.setBlock(10, DECK + 1, 13, Blocks.CAULDRON);
		ServerConstruct ship = launch(test, 8, DECK, 8);
		BlockPos wet = inYard(test, ship, 13, DECK, 9), dry = inYard(test, ship, 10, DECK, 11);
		Mob[] pig = {null, null};
		live(test, ship, t -> {
			steer(test, ship, Vec3.ZERO, Vec3.ZERO);
			switch (t) {
				case 5 -> {
					Object[][] cells = {{"палуба", 13, DECK + 1, 11, true}, {"крыша", 10, ROOF + 1, 11, true}, {"каюта", 10, DECK + 1, 11, false}, {"под стеклом", 9, DECK + 1, 9, false}};
					for (Object[] cell : cells) {
						int x = (int) cell[1], y = (int) cell[2], z = (int) cell[3];
						check(test, level.isRainingAt(inYard(test, ship, x, y, z)) == (boolean) cell[4], "двор, %s: дождь %s", cell[0], level.isRainingAt(inYard(test, ship, x, y, z)));
						check(test, level.isRainingAt(world(test, x, y, z)) == (boolean) cell[4], "мир, %s: дождь %s", cell[0], level.isRainingAt(world(test, x, y, z)));
					}
					check(test, !level.isRainingAt(world(test, 13, 1, 11)), "под кораблём дождь");
					check(test, level.isRainingAt(world(test, 5, 1, 11)), "рядом с кораблём дождя нет");
					level.setBlockAndUpdate(wet, Blocks.FARMLAND.defaultBlockState());
					level.setBlockAndUpdate(dry, Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, 5));
					for (BlockPos bed : new BlockPos[] {wet, dry}) {
						level.getBlockState(bed).randomTick(level, bed, level.getRandom());
					}
					check(test, level.getBlockState(wet).getValue(FarmBlock.MOISTURE) == FarmBlock.MAX_MOISTURE, "грядка под дождём: %s", level.getBlockState(wet));
					check(test, level.getBlockState(dry).getValue(FarmBlock.MOISTURE) == 4, "грядка в каюте: %s", level.getBlockState(dry));
					BlockPos full = inYard(test, ship, 14, DECK + 1, 13), empty = inYard(test, ship, 10, DECK + 1, 13);
					for (int i = 0; i < 400; i++) {
						level.tickPrecipitation(full);
						level.tickPrecipitation(empty);
					}
					check(test, level.getBlockState(full).is(Blocks.WATER_CAULDRON) && level.getBlockState(empty).is(Blocks.CAULDRON), "котлы: %s на палубе и %s в каюте", level.getBlockState(full), level.getBlockState(empty));
					// у самой стены каюты: середина его клетки мира может оказаться и снаружи
					pig[0] = stand(test, EntityType.PIG, 9.46, 11.5);
					pig[1] = stand(test, EntityType.PIG, 13.5, 11.5);
				}
				case 8 -> {
					pig[0].igniteForSeconds(8);
					pig[1].igniteForSeconds(8);
				}
				case 12 -> {
					check(test, pig[0].isOnFire(), "дождь потушил свинью в каюте");
					check(test, !pig[1].isOnFire(), "свинья горит под дождём на палубе");
					pig[0].discard();
					pig[1].discard();
					test.succeed();
				}
				default -> {
				}
			}
		});
	}

	/** Дождь попадает и в открытый трюм, который стоит в море ниже его уровня: для мира там вода. */
	@GameTest(structure = WIDE, environment = "dragonfly-test:rain", skyAccess = true, maxTicks = 100)
	public void rain_falls_into_an_open_hold(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 5, 0, 5, 18, 6, 18, Blocks.GLASS);
		fill(test, 6, 1, 6, 17, 5, 17, Blocks.WATER);
		fill(test, 6, 6, 6, 17, 6, 17, Blocks.AIR);
		fill(test, 8, 2, 8, 14, 6, 14, Blocks.OAK_PLANKS);
		fill(test, 8, 2, 8, 14, 2, 14, Blocks.STONE_BRICKS);
		fill(test, 9, 3, 9, 13, 6, 13, Blocks.AIR);
		fill(test, 9, 6, 9, 13, 6, 10, Blocks.OAK_PLANKS);
		ServerConstruct ship = launch(test, 8, 2, 8);
		live(test, ship, t -> {
			steer(test, ship, Vec3.ZERO, Vec3.ZERO);
			if (t == 10) {
				BlockPos inside = world(test, 11, 3, 12), roofed = world(test, 11, 3, 9), sea = world(test, 7, 3, 7);
				check(test, level.getBlockState(inside).is(Blocks.WATER), "проверка пуста: у мира в трюме %s", level.getBlockState(inside));
				check(test, level.canSeeSky(inside) && level.isRainingAt(inside), "в открытый трюм дождь не попадает");
				check(test, level.isRainingAt(inYard(test, ship, 11, 3, 12)), "и в его клетку двора");
				check(test, !level.isRainingAt(roofed) && !level.isRainingAt(sea), "дождь под палубой или под водой");
				Sky.Roof floor = Sky.roof(level, inside.getX() + 0.5, inside.getZ() + 0.5, world(test, 0, 6, 0).getY());
				check(test, floor != null, "капли до пола трюма не долетают");
				near(test, "пол трюма", ship.toWorld(Vec3.atBottomCenterOf(inYard(test, ship, 11, 3, 12))).y, floor.touch(), 0.001);
				Mob pig = test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(11.5, 3.05, 12.5));
				pig.igniteForSeconds(8);
				test.runAfterDelay(4, () -> {
					check(test, !pig.isOnFire() && !pig.isInWater(), "свинья в открытом трюме: горит %s, в воде %s", pig.isOnFire(), pig.isInWater());
					pig.discard();
					test.succeed();
				});
			}
		});
	}

	/**
	 * Как бы корабль ни лежал, отвес находит ровно тот блок, что и медленный перебор точек вертикали через сотую блока.
	 */
	@GameTest(structure = WIDE, environment = "dragonfly-test:rain", skyAccess = true, maxTicks = 200)
	public void a_plumb_line_misses_nothing(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		build(test);
		fill(test, 12, DECK + 1, 8, 12, DECK + 1, 14, Blocks.OAK_SLAB);
		fill(test, 13, DECK + 1, 8, 13, DECK + 3, 8, Blocks.OAK_FENCE);
		test.setBlock(15, DECK + 1, 14, Blocks.OAK_STAIRS);
		test.setBlock(14, DECK + 1, 10, Blocks.TORCH);
		test.setBlock(13, DECK, 12, Blocks.AIR);
		test.setBlock(15, DECK, 11, Blocks.OAK_SLAB.defaultBlockState().setValue(SlabBlock.WATERLOGGED, true));
		ServerConstruct ship = launch(test, 8, DECK, 8);
		RandomSource random = RandomSource.create(7);
		int[] hits = {0, 0};
		live(test, ship, t -> {
			steer(test, ship, new Vec3(0, t < 40 ? 1 : 0, 0), new Vec3(0.9, 0.7, 0.4));
			AABB bounds = ship.bounds();
			for (int i = 0; i < 30; i++) {
				double x = bounds.minX + random.nextDouble() * bounds.getXsize(), z = bounds.minZ + random.nextDouble() * bounds.getZsize(), ground = bounds.minY - 1;
				double height = bounds.maxY + 1;
				BlockState found = Blocks.AIR.defaultBlockState();
				while (height > ground && !Heightmap.Types.MOTION_BLOCKING.isOpaque().test(found)) {
					height -= 0.01;
					found = level.getBlockState(BlockPos.containing(ship.toYard(x, height, z)));
				}
				Sky.Roof roof = Sky.roof(level, x, z, ground);
				if (height <= ground) {
					// вертикаль могла срезать угол блока короче, чем на сотую
					check(test, roof == null || corner(level, ship, x, roof.height(), z), "отвес нашёл лишний блок %s, тик %d", roof, t);
					hits[1]++;
				} else {
					check(test, roof != null, "отвес пропустил %s, тик %d", found, t);
					if (Math.abs(roof.height() - height) > 0.0101) {
						check(test, roof.height() > height && corner(level, ship, x, roof.height(), z), "отвес остановился на высоте %.3f, а надо %.3f, тик %d", roof.height(), height, t);
					}
					check(test, roof.touch() <= roof.height() + 1e-6 && roof.touch() > roof.height() - 1.8, "капля долетит до %.3f, а блок на %.3f", roof.touch(), roof.height());
					hits[0]++;
				}
			}
			if (t == 100) {
				check(test, hits[0] > 1000 && hits[1] > 300, "проверка пуста: попаданий %d, промахов %d", hits[0], hits[1]);
				test.succeed();
			}
		});
	}

	/** Нашлось ли что-то на такой высоте, если смотреть чаще: вертикаль лишь срезала угол блока. */
	private static boolean corner(ServerLevel level, ServerConstruct ship, double x, double height, double z) {
		for (double down = 0; down < 0.0101; down += 1e-5) {
			if (Heightmap.Types.MOTION_BLOCKING.isOpaque().test(level.getBlockState(BlockPos.containing(ship.toYard(x, height - down, z))))) {
				return true;
			}
		}
		return false;
	}

	private static void climate(GameTestHelper test, ResourceKey<Biome> biome) {
		ServerLevel level = test.getLevel();
		AABB cell = test.getBounds().inflate(6);
		FillBiomeCommand.fill(level, BlockPos.containing(cell.getMinPosition()), BlockPos.containing(cell.getMaxPosition()), level.registryAccess().lookupOrThrow(Registries.BIOME).getOrThrow(biome));
	}

	/** Мороз: снег ложится на палубу и крышу, вода в бассейне замерзает, а в каюте и под кораблём чисто. На крутом крене снег не держится. */
	@GameTest(structure = WIDE, environment = "dragonfly-test:cold", skyAccess = true, maxTicks = 200)
	public void snow_settles_on_ships(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		climate(test, Biomes.SNOWY_PLAINS);
		fill(test, 0, 0, 0, 23, 0, 23, Blocks.STONE);
		build(test);
		test.setBlock(14, DECK, 12, Blocks.AIR);
		test.setBlock(14, DECK - 1, 12, Blocks.OAK_PLANKS);
		ServerConstruct ship = launch(test, 8, DECK, 8);
		BlockPos deck = inYard(test, ship, 13, DECK + 1, 10);
		live(test, ship, t -> {
			steer(test, ship, new Vec3(0, t > 10 && t < 40 ? 1 : 0, 0), new Vec3(t > 10 && t < 34 ? 1 : 0, 0, 0));
			if (t == 2) {
				level.setBlockAndUpdate(inYard(test, ship, 14, DECK, 12), Blocks.WATER.defaultBlockState());
			}
			if (t == 5) {
				for (int x = 4; x <= 17; x++) {
					for (int z = 4; z <= 17; z++) {
						level.tickPrecipitation(world(test, x, 0, z));
						level.tickPrecipitation(inYard(test, ship, x, DECK, z));
					}
				}
				for (int x = 4; x <= 17; x++) {
					for (int z = 4; z <= 17; z++) {
						boolean aboard = x >= 8 && x <= 15 && z >= 8 && z <= 14, cabin = aboard && x <= 11, pool = x == 14 && z == 12;
						check(test, level.getBlockState(world(test, x, 1, z)).is(Blocks.SNOW) == !aboard, "на земле в %d, %d: %s", x, z, level.getBlockState(world(test, x, 1, z)));
						if (aboard) {
							check(test, level.getBlockState(inYard(test, ship, x, DECK + 1, z)).is(Blocks.SNOW) == !(cabin || pool), "на палубе в %d, %d: %s", x, z, level.getBlockState(inYard(test, ship, x, DECK + 1, z)));
							check(test, level.getBlockState(inYard(test, ship, x, ROOF + 1, z)).is(Blocks.SNOW) == cabin, "на крыше в %d, %d: %s", x, z, level.getBlockState(inYard(test, ship, x, ROOF + 1, z)));
						}
					}
				}
				check(test, level.getBlockState(inYard(test, ship, 14, DECK, 12)).is(Blocks.ICE), "бассейн на палубе: %s", level.getBlockState(inYard(test, ship, 14, DECK, 12)));
			}
			if (t == 40) {
				double up = ship.frame().turnIn(new Vec3(0, 1, 0)).y;
				check(test, up < 0.6 && up > 0.1, "проверка пуста: палуба смотрит вверх на %.2f", up);
				level.setBlockAndUpdate(deck, Blocks.AIR.defaultBlockState());
				level.tickPrecipitation(deck);
				check(test, level.getBlockState(deck).isAir(), "снег лёг на отвесную палубу");
				climate(test, Biomes.PLAINS);
				test.succeed();
			}
		});
	}

	/**
	 * Молния бьёт в мачту, и медь на ней становится новой, а на громоотвод идёт откуда угодно и даёт сигнал — и на ходу, и с креном.
	 */
	@GameTest(structure = WIDE, environment = "dragonfly-test:storm", skyAccess = true, maxTicks = 200)
	public void lightning_strikes_the_mast(GameTestHelper test) {
		open(test);
		ServerLevel level = test.getLevel();
		build(test);
		fill(test, 13, DECK + 1, 11, 13, DECK + 6, 11, Blocks.OXIDIZED_COPPER);
		ServerConstruct ship = launch(test, 8, DECK, 8);
		BlockPos top = inYard(test, ship, 13, DECK + 6, 11), rod = top.above();
		ServerPlayer player = guest(test, GameType.CREATIVE);
		put(player, test.absoluteVec(new Vec3(4.5, 1, 4.5)));
		boolean[] powered = {false};
		Vec3[] tip = {null};
		live(test, ship, t -> {
			steer(test, ship, new Vec3(t > 20 ? 1 : 0, 0, 0), new Vec3(t > 20 && t < 40 ? 0.4 : 0, 0, 0));
			player.connection.tick();
			if (t == 5) {
				BlockPos target = ((ServerLevelAccessor) level).dragonfly$target(world(test, 13, 0, 11));
				check(test, target.equals(world(test, 13, DECK + 7, 11)), "молния метит в %s", local(test, target));
				check(test, level.isRainingAt(target), "над мачтой нет дождя");
				LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(level, EntitySpawnReason.EVENT);
				bolt.snapTo(ServerConstructs.of(level).storm.strike(target, Vec3.atBottomCenterOf(target)));
				level.addFreshEntity(bolt);
			} else if (t == 10) {
				check(test, level.getBlockState(top).is(Blocks.COPPER_BLOCK), "верх мачты: %s", level.getBlockState(top));
				level.setBlockAndUpdate(rod, Blocks.LIGHTNING_ROD.defaultBlockState());
			} else if (t == 60) {
				// корабль уже накренён и летит; столбец выбирает сама игра, а громоотвод перетягивает
				long seed = 0;
				while (RandomSource.create(seed).nextInt(100000) != 0) {
					seed++;
				}
				tip[0] = ship.toWorld(Vec3.atCenterOf(rod));
				level.random.setSeed(seed);
				level.tickThunder(level.getChunkAt(world(test, 2, 0, 2)));
				var bolts = level.getEntities(EntityType.LIGHTNING_BOLT, bolt -> bolt.isAlive() && bolt.position().distanceTo(tip[0]) < 2);
				check(test, bolts.size() == 1, "молний у громоотвода %d", bolts.size());
				near(test, "высота удара", tip[0].y + 0.5, bolts.getFirst().getY(), 0.01);
			}
			if (t > 60) {
				powered[0] |= level.getBlockState(rod).getValue(LightningRodBlock.POWERED);
				if (t == 66) {
					leave(player);
					check(test, powered[0], "громоотвод молчит");
					check(test, Math.abs(ship.frame().turnIn(new Vec3(0, 1, 0)).y) < 0.95, "проверка пуста: крена нет");
					test.succeed();
				}
			}
		});
	}
}
