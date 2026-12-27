package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.guest;
import static dev.dragonfly.gametest.Shipyard.inYard;
import static dev.dragonfly.gametest.Shipyard.launch;
import static dev.dragonfly.gametest.Shipyard.leave;
import static dev.dragonfly.gametest.Shipyard.open;
import static dev.dragonfly.gametest.Shipyard.play;
import static dev.dragonfly.gametest.Shipyard.put;
import static dev.dragonfly.gametest.Shipyard.steer;

import dev.dragonfly.construct.ServerConstruct;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.animal.allay.Allay;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.BellBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SculkSensorBlock;
import net.minecraft.world.level.block.SculkShriekerBlock;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;
import net.minecraft.world.level.block.state.properties.SculkSensorPhase;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Что слышно на корабле и что слышно от него: скалк, крикун, катализатор, колокол. Сервер, без окна. */
public class EchoTest {
	private static final int DECK = 3;

	/** Палуба 9×7, развёрнутая не будет: летит и кренится. */
	private static void deck(GameTestHelper test) {
		open(test);
		fill(test, 8, DECK, 8, 16, DECK, 14, Blocks.OAK_PLANKS);
	}

	private static void drift(GameTestHelper test, ServerConstruct ship, int t) {
		steer(test, ship, new Vec3(0.4, 0, 0), new Vec3(0, 0.3, 0.05));
	}

	private static boolean rings(ServerLevel level, BlockPos sensor) {
		return level.getBlockState(sensor).getValue(SculkSensorBlock.PHASE) == SculkSensorPhase.ACTIVE;
	}

	/** Датчик на палубе слышит упавшую на неё вещь: удар случился в мире, а датчик во дворе. Шерсть на палубе между ними его заглушает. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 200)
	public void a_sensor_aboard_hears_the_deck(GameTestHelper test) {
		deck(test);
		test.setBlock(9, DECK + 1, 11, Blocks.SCULK_SENSOR);
		test.setBlock(15, DECK + 1, 11, Blocks.SCULK_SENSOR);
		fill(test, 14, DECK + 1, 8, 14, DECK + 5, 14, Blocks.WHITE_WOOL);
		ServerConstruct ship = launch(test, 8, DECK, 8);
		BlockPos open = inYard(test, ship, 9, DECK + 1, 11), muffled = inYard(test, ship, 15, DECK + 1, 11);
		ServerLevel level = test.getLevel();
		Mob[] pig = {null};
		play(test, t -> {
			drift(test, ship, t);
			if (t == 20) {
				pig[0] = test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(0, 0, 0));
				Vec3 at = ship.toWorld(Vec3.atBottomCenterOf(inYard(test, ship, 12, DECK + 1, 11)));
				pig[0].setPos(ship.toWorld(ship.toYard(at)).add(0, 1.5, 0));
			}
			if (t > 20) {
				check(test, !rings(level, muffled), "датчик услышал сквозь шерсть");
			}
			if (t > 45 && rings(level, open)) {
				pig[0].discard();
				test.succeed();
			}
			check(test, t < 90, "датчик на палубе не услышал, как на неё упала свинья");
		});
	}

	/** Датчик на берегу слышит сундук корабля. А тот, что стоит за шерстяной стеной другого корабля, — нет. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 200)
	public void a_sensor_ashore_hears_a_chest_aboard(GameTestHelper test) {
		deck(test);
		test.setBlock(9, DECK + 1, 11, Blocks.CHEST);
		test.setBlock(4, DECK + 1, 11, Blocks.SCULK_SENSOR);
		test.setBlock(9, DECK + 1, 18, Blocks.SCULK_SENSOR);
		// перегородка: ни мир, ни корабль с сундуком о ней не знают
		fill(test, 5, DECK + 1, 16, 14, DECK + 6, 16, Blocks.WHITE_WOOL);
		ServerConstruct ship = launch(test, 8, DECK, 8), wall = launch(test, 5, DECK + 1, 16);
		ServerLevel level = test.getLevel();
		BlockPos near = test.absolutePos(new BlockPos(4, DECK + 1, 11)), hidden = test.absolutePos(new BlockPos(9, DECK + 1, 18));
		ServerPlayer player = guest(test, GameType.CREATIVE);
		play(test, t -> {
			steer(test, ship, Vec3.ZERO, Vec3.ZERO);
			steer(test, wall, Vec3.ZERO, Vec3.ZERO);
			player.connection.tick();
			if (t == 5) {
				player.setShiftKeyDown(true);
				put(player, ship.toWorld(Vec3.atBottomCenterOf(inYard(test, ship, 11, DECK + 1, 11))));
			}
			if (t == 60) {
				BlockPos chest = inYard(test, ship, 9, DECK + 1, 11);
				check(test, !rings(level, near), "датчик звенел и без сундука");
				player.setShiftKeyDown(false);
				player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(chest), Direction.UP, chest, false));
				check(test, player.hasContainerOpen(), "сундук не открылся");
			}
			if (t > 60) {
				check(test, !rings(level, hidden), "датчик услышал сквозь шерсть чужого корабля");
				if (rings(level, near)) {
					leave(player);
					test.succeed();
				}
			}
			check(test, t < 100, "датчик на берегу не услышал сундук");
		});
	}

	/** Наступить на датчик корабля — он ответит сразу, а не через тридцать миллионов блоков. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 200)
	public void a_sensor_aboard_feels_a_foot(GameTestHelper test) {
		deck(test);
		test.setBlock(12, DECK + 1, 11, Blocks.SCULK_SENSOR);
		ServerConstruct ship = launch(test, 8, DECK, 8);
		BlockPos sensor = inYard(test, ship, 12, DECK + 1, 11);
		ServerLevel level = test.getLevel();
		play(test, t -> {
			drift(test, ship, t);
			if (t == 20) {
				Mob cow = test.spawnWithNoFreeWill(EntityType.COW, Vec3.ZERO);
				cow.setPos(ship.toWorld(Vec3.atBottomCenterOf(sensor).add(0, 0.6, 0)));
			}
			if (t > 20 && rings(level, sensor)) {
				test.succeed();
			}
			check(test, t < 40, "датчик не почувствовал, что на нём стоят");
		});
	}

	/** Датчик услышал шаг, крикун услышал датчик — и предупредил тех, кто рядом с ним на палубе, а не весь мир. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 200)
	public void a_shrieker_aboard_warns_the_crew(GameTestHelper test) {
		deck(test);
		test.getLevel().setBlockAndUpdate(test.absolutePos(new BlockPos(12, DECK + 1, 11)), Blocks.SCULK_SHRIEKER.defaultBlockState().setValue(SculkShriekerBlock.CAN_SUMMON, true));
		test.setBlock(12, DECK + 1, 13, Blocks.SCULK_SENSOR);
		ServerConstruct ship = launch(test, 8, DECK, 8);
		BlockPos shrieker = inYard(test, ship, 12, DECK + 1, 11);
		ServerPlayer player = guest(test, GameType.SURVIVAL), far = guest(test, GameType.SURVIVAL);
		put(far, Vec3.atBottomCenterOf(test.absolutePos(new BlockPos(1, 60, 1))));
		play(test, t -> {
			steer(test, ship, Vec3.ZERO, Vec3.ZERO);
			player.connection.tick();
			if (t == 5) {
				put(player, ship.toWorld(Vec3.atBottomCenterOf(inYard(test, ship, 14, DECK + 1, 11))));
			}
			if (t == 20) {
				test.getLevel().gameEvent(GameEvent.STEP, player.position(), GameEvent.Context.of(player));
			}
			if (t > 20 && player.getWardenSpawnTracker().orElseThrow().getWarningLevel() == 1) {
				check(test, test.getLevel().getBlockState(shrieker).getValue(SculkShriekerBlock.SHRIEKING), "крикун предупредил молча");
				check(test, far.getWardenSpawnTracker().orElseThrow().getWarningLevel() == 0, "крикун напугал того, кто далеко");
				leave(player);
				leave(far);
				test.succeed();
			}
			check(test, t < 60, "крикун на корабле промолчал");
		});
	}

	/** Гибель на палубе достаётся ближайшему катализатору — тому, что на корабле, и скалк растёт на палубе, а не на земле под ней. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 200)
	public void a_catalyst_aboard_takes_its_own(GameTestHelper test) {
		open(test);
		fill(test, 8, DECK, 8, 16, DECK, 14, Blocks.DIRT);
		fill(test, 8, DECK - 1, 8, 16, DECK - 1, 14, Blocks.OAK_PLANKS);
		test.setBlock(9, DECK, 9, Blocks.SCULK_CATALYST);
		fill(test, 8, 0, 8, 16, 0, 14, Blocks.DIRT);
		// и на земле под кораблём есть кому слышать, но он дальше
		test.setBlock(14, 0, 12, Blocks.SCULK_CATALYST);
		ServerConstruct ship = Shipyard.assemble(test, 8, DECK - 1, 8, 16, DECK, 14);
		ServerLevel level = test.getLevel();
		play(test, t -> {
			steer(test, ship, Vec3.ZERO, Vec3.ZERO);
			if (t == 20) {
				Mob cow = test.spawnWithNoFreeWill(EntityType.COW, new Vec3(10.5, DECK + 1.02, 10.5));
				cow.setPos(ship.toWorld(Vec3.atBottomCenterOf(inYard(test, ship, 10, DECK + 1, 10))));
				cow.setLastHurtByPlayer(guest(test, GameType.SURVIVAL), 100);
				cow.kill(level);
			}
			if (t > 20) {
				check(test, Shipyard.find(test, Blocks.SCULK).isEmpty(), "скалк вырос на земле под кораблём");
				boolean grew = BlockPos.betweenClosedStream(inYard(test, ship, 8, DECK, 8), inYard(test, ship, 16, DECK, 14)).anyMatch(pos -> level.getBlockState(pos).is(Blocks.SCULK));
				if (grew) {
					test.succeed();
				}
			}
			check(test, t < 120, "скалк на палубе не вырос");
		});
	}

	/** Нотный блок позвал тихоню, и корабль взлетел: вещь она несёт к блоку, а не туда, где он стоял, когда зазвучал. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 700)
	public void an_allay_brings_it_to_a_noteblock_aboard(GameTestHelper test) {
		deck(test);
		test.setBlock(12, DECK + 1, 11, Blocks.NOTE_BLOCK);
		ServerConstruct ship = launch(test, 8, DECK, 8);
		BlockPos note = inYard(test, ship, 12, DECK + 1, 11);
		ServerLevel level = test.getLevel();
		ServerPlayer player = guest(test, GameType.SURVIVAL);
		put(player, Vec3.atBottomCenterOf(test.absolutePos(new BlockPos(2, 1, 2))));
		Allay allay = test.spawn(EntityType.ALLAY, new Vec3(4.5, 2, 11.5));
		allay.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.AMETHYST_SHARD));
		allay.getInventory().addItem(new ItemStack(Items.AMETHYST_SHARD));
		play(test, t -> {
			// поднялись и зависли: за уходящим вверх кораблём тихоня может гнаться сколько угодно
			steer(test, ship, new Vec3(0, t < 10 || t > 90 ? 0 : 2, 0), new Vec3(0, 0.3, 0));
			player.connection.tick();
			if (t == 5) {
				level.getBlockState(note).attack(level, note, player);
			}
			if (t == 30) {
				GlobalPos liked = allay.getBrain().getMemory(MemoryModuleType.LIKED_NOTEBLOCK_POSITION).orElse(null);
				check(test, liked != null && liked.pos().equals(note), "тихоня запомнила не тот блок: %s вместо %s", liked, note);
			}
			for (ItemEntity shard : level.getEntitiesOfClass(ItemEntity.class, ship.bounds().inflate(4), shard -> shard.getOwner() == allay)) {
				double far = ship.toYard(shard.position()).distanceTo(Vec3.atCenterOf(note));
				check(test, far < 5, "вещь брошена в %.1f блока от нотного блока", far);
				check(test, t > 20, "вещь брошена раньше, чем позвали");
				leave(player);
				allay.discard();
				shard.discard();
				test.succeed();
			}
			// в самой игре она может зависнуть в трёх блоках, откуда ещё не бросают, и ждать, пока её не отнесёт ближе
			check(test, t < 650, "тихоня не принесла вещь: она в %.1f блока от нотного блока", ship.toYard(allay.position()).distanceTo(Vec3.atCenterOf(note)));
		});
	}

	/** Под проигрыватель летящего корабля тихоня танцует, пока он играет. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 200)
	public void an_allay_dances_to_a_jukebox_aboard(GameTestHelper test) {
		deck(test);
		test.setBlock(12, DECK + 1, 11, Blocks.JUKEBOX);
		for (int x = 9; x <= 13; x++) {
			for (int y = DECK + 1; y <= DECK + 5; y++) {
				for (int z = 9; z <= 13; z++) {
					if (x == 9 || x == 13 || y == DECK + 5 || z == 9 || z == 13) {
						test.setBlock(x, y, z, Blocks.GLASS);
					}
				}
			}
		}
		ServerConstruct ship = launch(test, 8, DECK, 8);
		BlockPos box = inYard(test, ship, 12, DECK + 1, 11);
		ServerLevel level = test.getLevel();
		Allay allay = test.spawn(EntityType.ALLAY, Vec3.ZERO);
		allay.setPos(ship.toWorld(Vec3.atCenterOf(inYard(test, ship, 11, DECK + 2, 11))));
		play(test, t -> {
			steer(test, ship, new Vec3(0, 3, 0), new Vec3(0, 0.3, 0));
			JukeboxBlockEntity music = (JukeboxBlockEntity) level.getBlockEntity(box);
			if (t == 20) {
				check(test, !allay.isDancing(), "тихоня танцует без музыки");
				music.setTheItem(new ItemStack(Items.MUSIC_DISC_CAT));
			}
			if (t > 45 && t < 110) {
				check(test, allay.isDancing(), "тихоня сбилась с танца на тике %d", t);
			}
			if (t == 110) {
				music.setTheItem(ItemStack.EMPTY);
			}
			if (t == 140) {
				check(test, !allay.isDancing(), "музыка кончилась, а тихоня танцует");
				allay.discard();
				test.succeed();
			}
		});
	}

	/** Колокол корабля слышат и на берегу. */
	@GameTest(structure = WIDE, skyAccess = true, maxTicks = 100)
	public void a_bell_aboard_is_heard_ashore(GameTestHelper test) {
		deck(test);
		test.setBlock(12, DECK + 1, 11, Blocks.BELL);
		ServerConstruct ship = launch(test, 8, DECK, 8);
		BlockPos bell = inYard(test, ship, 12, DECK + 1, 11);
		fill(test, 1, 0, 1, 3, 0, 3, Blocks.STONE);
		LivingEntity villager = test.spawnWithNoFreeWill(EntityType.VILLAGER, new Vec3(2.5, 1, 2.5));
		play(test, t -> {
			drift(test, ship, t);
			if (t == 20) {
				check(test, villager.getBrain().getMemory(MemoryModuleType.HEARD_BELL_TIME).isEmpty(), "житель слышал колокол раньше звона");
				((BellBlock) Blocks.BELL).attemptToRing(test.getLevel(), bell, Direction.NORTH);
			}
			if (t == 25) {
				check(test, villager.getBrain().getMemory(MemoryModuleType.HEARD_BELL_TIME).isPresent(), "житель на берегу не услышал колокол корабля");
				test.succeed();
			}
		});
	}
}
