package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.enter;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.find;
import static dev.dragonfly.gametest.Shipyard.guest;
import static dev.dragonfly.gametest.Shipyard.inYard;
import static dev.dragonfly.gametest.Shipyard.knock;
import static dev.dragonfly.gametest.Shipyard.launch;
import static dev.dragonfly.gametest.Shipyard.leave;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.open;
import static dev.dragonfly.gametest.Shipyard.play;
import static dev.dragonfly.gametest.Shipyard.put;
import static dev.dragonfly.gametest.Shipyard.steer;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Figure;
import dev.dragonfly.entity.Recall;
import dev.dragonfly.yard.Yard;
import java.util.Optional;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.config.PrepareSpawnTask;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.entity.animal.turtle.Turtle;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;

/** Кто помнит блоки по координатам, помнит их и после сборки, посадки и раскола корабля. Сервер, без окна. */
public class RecallTest {
	private static final int DECK = 3;
	private static final BlockPos BED = new BlockPos(14, DECK + 1, 8), COMPOSTER = new BlockPos(7, DECK + 1, 8), HIVE = new BlockPos(9, DECK + 1, 8),
			LODESTONE = new BlockPos(11, DECK + 1, 8), BELL = new BlockPos(6, DECK + 1, 10), CHEST = new BlockPos(7, DECK + 1, 13), FLOWER = new BlockPos(15, DECK, 14);

	private static void bed(GameTestHelper test, BlockPos head) {
		BlockState half = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.EAST);
		test.setBlock(head.west(), half);
		test.setBlock(head, half.setValue(BedBlock.PART, BedPart.HEAD));
	}

	private static void deck(GameTestHelper test) {
		fill(test, 6, DECK, 7, 15, DECK, 14, Blocks.OAK_PLANKS);
		bed(test, BED);
		test.setBlock(COMPOSTER, Blocks.COMPOSTER);
		test.setBlock(HIVE, Blocks.BEEHIVE);
		test.setBlock(LODESTONE, Blocks.LODESTONE);
		test.setBlock(BELL, Blocks.BELL);
		test.setBlock(CHEST, Blocks.CHEST);
	}

	/** Место занимают так же, как это делает сама игра. */
	private static void claim(GameTestHelper test, Villager villager, MemoryModuleType<GlobalPos> memory, BlockPos pos) {
		check(test, test.getLevel().getPoiManager().take(type -> true, (type, at) -> at.equals(pos), pos, 1).isPresent(), "место %s не занять", pos);
		villager.getBrain().setMemory(memory, GlobalPos.of(test.getLevel().dimension(), pos));
	}

	private static ItemStack compass(ServerLevel level, BlockPos to) {
		ItemStack compass = new ItemStack(Items.COMPASS);
		compass.set(DataComponents.LODESTONE_TRACKER, new LodestoneTracker(Optional.of(GlobalPos.of(level.dimension(), to)), true));
		return compass;
	}

	private static BlockPos target(ItemStack compass) {
		return compass.get(DataComponents.LODESTONE_TRACKER).target().map(GlobalPos::pos).orElse(null);
	}

	private static ServerPlayer.RespawnConfig home(ServerLevel level, BlockPos bed) {
		return new ServerPlayer.RespawnConfig(LevelData.RespawnData.of(level.dimension(), bed, 0, 0), false);
	}

	private static CompoundTag save(Villager villager) {
		try (ProblemReporter.ScopedCollector problems = new ProblemReporter.ScopedCollector(LogUtils.getLogger())) {
			TagValueOutput tag = TagValueOutput.createWithContext(problems, villager.registryAccess());
			villager.saveWithoutId(tag);
			return tag.buildResult();
		}
	}

	private static Villager load(ServerLevel level, CompoundTag tag) {
		Villager villager = EntityType.VILLAGER.create(level, EntitySpawnReason.LOAD);
		try (ProblemReporter.ScopedCollector problems = new ProblemReporter.ScopedCollector(LogUtils.getLogger())) {
			villager.load(TagValueInput.create(problems, level.registryAccess(), tag));
		}
		level.addFreshEntity(villager);
		return villager;
	}

	/** Все, кто помнит что-то на корабле. */
	private static final class Keepers {
		final GameTestHelper test;
		final ServerLevel level;
		final Villager villager;
		final Bee bee;
		final Turtle turtle;
		final ServerPlayer player;

		/** Пока всё это стоит на земле. */
		Keepers(GameTestHelper test) {
			this.test = test;
			level = test.getLevel();
			villager = test.spawnWithNoFreeWill(EntityType.VILLAGER, new Vec3(8.5, DECK + 1, 10.5));
			claim(test, villager, MemoryModuleType.HOME, test.absolutePos(BED));
			claim(test, villager, MemoryModuleType.JOB_SITE, test.absolutePos(COMPOSTER));
			bee = test.spawnWithNoFreeWill(EntityType.BEE, new Vec3(9.5, DECK + 1, 11.5));
			bee.setHivePos(test.absolutePos(HIVE));
			bee.setSavedFlowerPos(test.absolutePos(FLOWER));
			turtle = test.spawnWithNoFreeWill(EntityType.TURTLE, new Vec3(12.5, DECK + 1, 11.5));
			turtle.setHomePos(test.absolutePos(FLOWER));
			player = guest(test, GameType.SURVIVAL);
			put(player, test.absoluteVec(new Vec3(10.5, DECK + 1, 12.5)));
			player.setRespawnPosition(home(level, test.absolutePos(BED)), false);
			player.getInventory().setItem(3, compass(level, test.absolutePos(LODESTONE)));
			test.getBlockEntity(CHEST, BaseContainerBlockEntity.class).setItem(3, compass(level, test.absolutePos(LODESTONE)));
		}

		void check(String when, BlockPos bed, BlockPos composter, BlockPos hive, BlockPos flower, BlockPos lodestone) {
			same(when, "дом жителя", bed, villager.getBrain().getMemory(MemoryModuleType.HOME).map(GlobalPos::pos).orElse(null));
			same(when, "работа жителя", composter, villager.getBrain().getMemory(MemoryModuleType.JOB_SITE).map(GlobalPos::pos).orElse(null));
			taken(when, bed, PoiTypes.HOME);
			taken(when, composter, PoiTypes.FARMER);
			same(when, "улей пчелы", hive, bee.getHivePos());
			same(when, "цветок пчелы", flower, bee.getSavedFlowerPos());
			same(when, "берег черепахи", flower, turtle.homePos);
			same(when, "дом игрока", bed, player.getRespawnConfig().respawnData().pos());
			same(when, "компас", lodestone, target(player.getInventory().getItem(3)));
		}

		private void same(String when, String what, BlockPos expected, BlockPos actual) {
			Shipyard.check(test, expected.equals(actual), "%s: %s — %s, а должен быть %s", when, what, actual, expected);
		}

		/** Место числится ровно за одним: не потеряно и не занято дважды. */
		void taken(String when, BlockPos pos, ResourceKey<PoiType> type) {
			Shipyard.check(test, level.getPoiManager().getType(pos).filter(kind -> kind.is(type)).isPresent(), "%s: в %s нет места %s", when, pos, type);
			Shipyard.check(test, Recall.owners(level, pos) == 1, "%s: за местом %s числится %d", when, pos, Recall.owners(level, pos));
		}

		void leave() {
			villager.discard();
			bee.discard();
			turtle.discard();
			Shipyard.leave(player);
		}
	}

	private static BlockPos head(GameTestHelper test) {
		return test.absolutePos(find(test, state -> state.getBlock() instanceof BedBlock && state.getValue(BedBlock.PART) == BedPart.HEAD).getFirst());
	}

	/** На сколько двор сдвинут от мира, пока корабль стоит там, где его собрали. */
	private static BlockPos shift(GameTestHelper test, ServerConstruct ship) {
		return inYard(test, ship, 0, 0, 0).subtract(test.absolutePos(BlockPos.ZERO));
	}

	private static void land(GameTestHelper test, ServerConstruct ship) {
		try {
			ServerConstructs.of(test.getLevel()).land(ship, null);
		} catch (AssemblyException refused) {
			throw test.assertionException(refused.reason());
		}
	}

	private static boolean landed(GameTestHelper test, ServerConstruct ship) {
		return ServerConstructs.of(test.getLevel()).get(ship.id) == null;
	}

	/** Сборка по команде — посреди очереди дел сервера, где всё, что можно, откладывают на потом. Потом корабль поворачивается и садится. */
	@GameTest(structure = WIDE, maxTicks = 300)
	public void everyone_remembers_a_ship_that_sailed_and_landed(GameTestHelper test) {
		open(test);
		deck(test);
		ServerLevel level = test.getLevel();
		MinecraftServer server = level.getServer();
		Keepers keepers = new Keepers(test);
		// этот житель помнит тоже, но в миг сборки и посадки его нет в мире
		Villager away = test.spawnWithNoFreeWill(EntityType.VILLAGER, new Vec3(8.5, DECK + 1, 12.5));
		claim(test, away, MemoryModuleType.MEETING_POINT, test.absolutePos(BELL));
		CompoundTag stored = save(away);
		away.setRemoved(Entity.RemovalReason.UNLOADED_TO_CHUNK);
		ServerConstruct[] ship = {null};
		BlockPos[] shift = {null};
		server.schedule(new TickTask(server.getTickCount(), () -> {
			ship[0] = launch(test, 6, DECK, 7);
			shift[0] = shift(test, ship[0]);
		}));
		play(test, t -> {
			check(test, t < 5 || ship[0] != null, "корабль не собран");
			if (ship[0] == null) {
				return;
			}
			keepers.player.connection.tick();
			if (!landed(test, ship[0])) {
				keepers.check("в полёте", at(test, BED, shift[0]), at(test, COMPOSTER, shift[0]), at(test, HIVE, shift[0]), at(test, FLOWER, shift[0]), at(test, LODESTONE, shift[0]));
				keepers.taken("в полёте", at(test, BELL, shift[0]), PoiTypes.MEETING);
				if (t < 30) {
					steer(test, ship[0], Vec3.ZERO, new Vec3(0, 1.2, 0));
				} else if (t == 30) {
					returns(test, stored, at(test, BELL, shift[0]));
					land(test, ship[0]);
				}
				check(test, t < 100, "садился слишком долго");
				return;
			}
			BlockPos lodestone = test.absolutePos(find(test, Blocks.LODESTONE).getFirst()), flower = ServerConstructs.of(level).trail().follow(at(test, FLOWER, shift[0]));
			check(test, !Yard.contains(flower) && level.getBlockState(flower).is(Blocks.OAK_PLANKS), "в %s нет угла палубы", flower);
			keepers.check("после посадки", head(test), test.absolutePos(find(test, Blocks.COMPOSTER).getFirst()), test.absolutePos(find(test, Blocks.BEEHIVE).getFirst()), flower, lodestone);
			// этот компас всё время пролежал в сундуке
			ItemStack kept = test.getBlockEntity(find(test, Blocks.CHEST).getFirst(), BaseContainerBlockEntity.class).getItem(3);
			Optional<BlockPos> found = kept.get(DataComponents.LODESTONE_TRACKER).tick(level).target().map(GlobalPos::pos);
			check(test, found.equals(Optional.of(lodestone)), "компас из сундука ведёт в %s, а магнетит в %s", found, lodestone);
			BlockPos bell = test.absolutePos(find(test, Blocks.BELL).getFirst());
			keepers.taken("после посадки", bell, PoiTypes.MEETING);
			returns(test, stored, bell);
			keepers.leave();
			test.succeed();
		});
	}

	private static BlockPos at(GameTestHelper test, BlockPos pos, BlockPos shift) {
		return test.absolutePos(pos).offset(shift);
	}

	/** Житель, записанный на диск ещё до отплытия, возвращается и помнит место встречи там, где оно теперь. */
	private static void returns(GameTestHelper test, CompoundTag stored, BlockPos meeting) {
		Villager back = load(test.getLevel(), stored);
		Optional<BlockPos> place = back.getBrain().getMemory(MemoryModuleType.MEETING_POINT).map(GlobalPos::pos);
		back.setRemoved(Entity.RemovalReason.UNLOADED_TO_CHUNK);
		check(test, place.equals(Optional.of(meeting)), "вернувшийся помнит %s, а место в %s", place, meeting);
	}

	/** Игрок вышел из игры, а его дом тем временем отправили в плавание. Он возродится на корабле, а когда корабль сядет — на берегу. */
	@GameTest(structure = WIDE, maxTicks = 400)
	public void an_absent_player_finds_his_bed(GameTestHelper test) {
		open(test);
		deck(test);
		ServerLevel level = test.getLevel();
		ServerPlayer sleeper = guest(test, GameType.SURVIVAL);
		put(sleeper, test.absoluteVec(new Vec3(3.5, 1, 3.5)));
		sleeper.setRespawnPosition(home(level, test.absolutePos(BED)), false);
		GameProfile profile = sleeper.getGameProfile();
		leave(sleeper);
		ServerConstruct ship = launch(test, 6, DECK, 7);
		BlockPos bed = at(test, BED, shift(test, ship));
		PrepareSpawnTask[] task = {null};
		int[] stage = {0};
		live(test, ship, t -> {
			check(test, t < 380, "остановился на шаге %d", stage[0]);
			if (!landed(test, ship) && stage[0] < 3) {
				steer(test, ship, Vec3.ZERO, t < 25 ? new Vec3(0, 1.2, 0) : Vec3.ZERO);
			}
			switch (stage[0]) {
				case 0, 3 -> {
					if (stage[0] == 0 && t > 25 || stage[0] == 3 && landed(test, ship)) {
						task[0] = knock(test, profile);
						stage[0]++;
					}
				}
				case 1, 4 -> {
					if (Shipyard.answered(task[0])) {
						ServerPlayer back = enter(task[0], profile);
						TeleportTransition home = back.findRespawnPositionAndUseSpawnBlock(false, TeleportTransition.DO_NOTHING);
						Vec3 pillow = stage[0] == 1 ? ship.toWorld(Vec3.atBottomCenterOf(bed)) : Vec3.atBottomCenterOf(head(test));
						leave(back);
						check(test, !home.missingRespawnBlock(), "шаг %d: кровать не нашлась", stage[0]);
						check(test, home.position().distanceTo(pillow) < 3, "шаг %d: возродился бы в %s, а кровать в %s", stage[0], home.position(), pillow);
						stage[0]++;
					}
				}
				case 2 -> {
					land(test, ship);
					stage[0]++;
				}
				default -> test.succeed();
			}
		});
	}

	/** Корабль собрали и посадили, а житель даже не проснулся. */
	@GameTest(structure = WIDE, environment = "dragonfly-test:night", maxTicks = 300)
	public void a_sleeper_does_not_notice(GameTestHelper test) {
		open(test);
		deck(test);
		ServerLevel level = test.getLevel();
		Villager villager = test.spawn(EntityType.VILLAGER, new Vec3(12.5, DECK + 1, 9.5));
		BlockPos bed = test.absolutePos(BED);
		claim(test, villager, MemoryModuleType.HOME, bed);
		villager.startSleeping(bed);
		ServerConstruct ship = launch(test, 6, DECK, 7);
		BlockPos aboard = bed.offset(shift(test, ship));
		int[] down = {0};
		play(test, t -> {
			check(test, villager.isSleeping(), "проснулся на тике %d: %s", t, down[0] == 0 ? "на корабле" : "после посадки");
			BlockPos lies = villager.getSleepingPos().orElseThrow();
			if (!landed(test, ship)) {
				check(test, lies.equals(aboard) && Figure.sole(ship, villager).subtract(Vec3.upFromBottomCenterOf(aboard, 0.625)).length() < 0.08, "спит в %s (%s), а кровать — %s", lies, Figure.sole(ship, villager).subtract(Vec3.atLowerCornerOf(aboard)), aboard);
				steer(test, ship, Vec3.ZERO, t > 5 && t < 30 ? new Vec3(0, 1.2, 0) : Vec3.ZERO);
				if (t == 40) {
					land(test, ship);
				}
				check(test, t < 140, "садился слишком долго");
			} else {
				check(test, lies.equals(head(test)) && villager.position().subtract(Vec3.upFromBottomCenterOf(lies, 0.625)).length() < 0.08, "спит в %s, а кровать — %s", villager.position(), head(test));
				if (++down[0] == 40) {
					check(test, level.getBlockState(lies).getValue(BedBlock.OCCUPIED), "кровать не занята");
					villager.discard();
					test.succeed();
				}
			}
		});
	}

	/** Каюта отломилась вместе с кроватью: житель помнит свою кровать на обломке, а улей — на том, что осталось. */
	@GameTest(structure = WIDE, maxTicks = 200)
	public void a_bed_goes_with_its_half(GameTestHelper test) {
		open(test);
		fill(test, 2, DECK, 7, 12, DECK, 14, Blocks.OAK_PLANKS);
		test.setBlock(13, DECK, 10, Blocks.OAK_PLANKS);
		fill(test, 14, DECK, 9, 17, DECK, 11, Blocks.OAK_PLANKS);
		BlockPos cot = new BlockPos(16, DECK + 1, 10);
		bed(test, cot);
		test.setBlock(HIVE, Blocks.BEEHIVE);
		Villager villager = test.spawnWithNoFreeWill(EntityType.VILLAGER, new Vec3(5.5, DECK + 1, 12.5));
		claim(test, villager, MemoryModuleType.HOME, test.absolutePos(cot));
		Bee bee = test.spawnWithNoFreeWill(EntityType.BEE, new Vec3(6.5, DECK + 1, 12.5));
		bee.setHivePos(test.absolutePos(HIVE));
		ServerLevel level = test.getLevel();
		ServerConstruct ship = launch(test, 2, DECK, 7);
		BlockPos shift = shift(test, ship), was = at(test, cot, shift), hive = at(test, HIVE, shift);
		live(test, ship, t -> {
			steer(test, ship, Vec3.ZERO, Vec3.ZERO);
			BlockPos now = villager.getBrain().getMemory(MemoryModuleType.HOME).map(GlobalPos::pos).orElse(null);
			check(test, hive.equals(bee.getHivePos()), "улей остался, а пчела помнит его в %s", bee.getHivePos());
			if (t == 5) {
				check(test, was.equals(now), "до раскола дом в %s", now);
				level.destroyBlock(at(test, new BlockPos(13, DECK, 10), shift), false);
			} else if (t == 15) {
				ServerConstruct half = now == null ? null : ServerConstructs.at(level, now);
				check(test, half != null && half != ship, "дом остался в %s", now);
				BlockState state = level.getBlockState(now);
				check(test, state.getBlock() instanceof BedBlock && state.getValue(BedBlock.PART) == BedPart.HEAD, "в %s не кровать, а %s", now, state);
				check(test, ServerConstructs.of(level).trail().follow(was).equals(now), "след ведёт в %s", ServerConstructs.of(level).trail().follow(was));
				villager.discard();
				bee.discard();
				test.succeed();
			}
		});
	}

	/** Корабль собран в тот самый миг, когда поршень уже получил сигнал, но ещё не шагнул. Кругом него всё своё, и второго сигнала не будет. */
	@GameTest(maxTicks = 40)
	public void a_piston_caught_in_mid_step_still_pushes(GameTestHelper test) {
		fill(test, 1, 2, 1, 5, 4, 5, Blocks.OAK_PLANKS);
		test.setBlock(3, 3, 3, Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.UP));
		test.setBlock(3, 3, 4, Blocks.REDSTONE_BLOCK);
		test.setBlock(3, 4, 3, Blocks.GOLD_BLOCK);
		check(test, !test.getBlockState(new BlockPos(3, 3, 3)).getValue(PistonBaseBlock.EXTENDED), "поршень шагнул раньше времени");
		ServerConstruct ship = launch(test, 1, 2, 1);
		BlockPos shift = shift(test, ship);
		live(test, ship, t -> {
			steer(test, ship, Vec3.ZERO, Vec3.ZERO);
			if (t == 10) {
				BlockState piston = test.getLevel().getBlockState(at(test, new BlockPos(3, 3, 3), shift));
				check(test, piston.getValue(PistonBaseBlock.EXTENDED), "поршень так и не шагнул");
				check(test, test.getLevel().getBlockState(at(test, new BlockPos(3, 5, 3), shift)).is(Blocks.GOLD_BLOCK), "золото не поднялось");
				test.succeed();
			}
		});
	}

	/** Погиб на палубе: компас возвращения ведёт на неё, а не туда, где она была. */
	@GameTest(maxTicks = 80)
	public void a_death_aboard_is_remembered_aboard(GameTestHelper test) {
		fill(test, 1, 3, 1, 6, 3, 6, Blocks.OAK_PLANKS);
		ServerConstruct ship = launch(test, 1, 3, 1);
		ServerPlayer player = guest(test, GameType.SURVIVAL);
		live(test, ship, t -> {
			steer(test, ship, Vec3.ZERO, new Vec3(0, 0.6, 0));
			player.connection.tick();
			if (t == 2) {
				put(player, ship.toWorld(Vec3.atBottomCenterOf(inYard(test, ship, 5, 4, 5))));
			} else if (t == 20) {
				BlockPos cell = BlockPos.containing(Figure.sole(ship, player).add(0, 0.1, 0));
				player.kill(test.getLevel());
				Optional<BlockPos> where = player.getLastDeathLocation().map(GlobalPos::pos);
				leave(player);
				check(test, where.equals(Optional.of(cell)) && ServerConstructs.at(test.getLevel(), cell) == ship, "погиб в %s, а помнит %s", cell, where);
				test.succeed();
			}
		});
	}
}
