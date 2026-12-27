package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.column;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.guest;
import static dev.dragonfly.gametest.Shipyard.inYard;
import static dev.dragonfly.gametest.Shipyard.launch;
import static dev.dragonfly.gametest.Shipyard.leave;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.open;
import static dev.dragonfly.gametest.Shipyard.put;
import static dev.dragonfly.gametest.Shipyard.steer;

import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.Stowaways;
import dev.dragonfly.entity.Ride;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Мобы, которые заводятся на корабле сами: в темноте и у спавнера. Сервер, без окна. */
public class StowawayTest {
	/** На столько блоков выше площадки висит тёмный корабль. */
	private static final int UP = 60;

	/** Все такие, кто сейчас в этой коробке корабля. Коробка — от угла площадки, а он на своём месте двора с самого спуска. */
	private static <T extends Mob> List<T> inside(GameTestHelper test, ServerConstruct ship, BlockPos corner, Class<T> who, AABB room) {
		return test.getLevel().getEntitiesOfClass(who, ship.bounds().inflate(2), one -> room.contains(ship.toYard(one.position().add(0, 0.05, 0)).subtract(Vec3.atLowerCornerOf(corner))));
	}

	/** Столько раз игра попробует кого-нибудь завести: сама она на это потратила бы минуты. */
	private static void crowd(ServerLevel level, ServerConstruct ship) {
		for (int i = 0; i < 6000; i++) {
			Stowaways.board(level, ship, level.getChunkSource().getLastSpawnState(), List.of(MobCategory.MONSTER));
		}
	}

	/**
	 * В тёмном трюме заводятся монстры, как в любом тёмном доме, а при фонарях — нет. Корабль поплыл — плывут и они. Висит он высоко:
	 * на проверочном сервере под площадками лежит точка возрождения мира, а ближе 24 блоков к ней игра никого не заводит, и к кораблю тоже.
	 */
	@GameTest(structure = WIDE, environment = "dragonfly-test:hold", maxTicks = 160, skyAccess = true)
	public void monsters_board_a_dark_hold(GameTestHelper test) {
		open(test);
		fill(test, 6, UP, 6, 17, UP + 5, 17, Blocks.STONE_BRICKS);
		fill(test, 7, UP + 1, 7, 16, UP + 4, 16, Blocks.AIR);
		ServerLevel level = test.getLevel();
		ServerConstruct ship = launch(test, 6, UP, 6);
		// ближе 24 блоков от игрока никто не появится
		ServerPlayer player = guest(test, GameType.CREATIVE);
		put(player, test.absoluteVec(new Vec3(12, UP + 50, 12)));
		// шаг живого игрока: по нему игра и помнит, в каком он чанке
		level.getChunkSource().move(player);
		AABB hold = new AABB(7, UP + 1, 7, 17, UP + 5, 17);
		BlockPos corner = inYard(test, ship, 0, 0, 0);
		Vec3[] start = {ship.toWorld(Vec3.atCenterOf(corner))};
		int[] crew = {0};
		live(test, ship, t -> {
			steer(test, ship, t > 40 && t < 70 ? new Vec3(1, 2, 0) : Vec3.ZERO, t > 40 && t < 70 ? new Vec3(0, 0.5, 0) : Vec3.ZERO);
			if (t == 30) {
				crowd(level, ship);
				List<Monster> aboard = inside(test, ship, corner, Monster.class, hold);
				check(test, !aboard.isEmpty(), "в тёмном трюме никого");
				crew[0] = aboard.size();
				for (Monster one : aboard) {
					one.setPersistenceRequired();
					check(test, Ride.host(one) == ship, "%s не на корабле", one);
				}
			} else if (t == 75) {
				List<Monster> aboard = inside(test, ship, corner, Monster.class, hold);
				check(test, ship.toWorld(Vec3.atCenterOf(corner)).distanceTo(start[0]) > 2, "корабль не сдвинулся");
				check(test, aboard.size() == crew[0], "было %d, а доплыло %d", crew[0], aboard.size());
				level.getEntitiesOfClass(Monster.class, ship.bounds().inflate(4)).forEach(Entity::discard);
				for (int i = 0; i < 9; i++) {
					level.setBlockAndUpdate(corner.offset(8 + i % 3 * 4 - i % 3 / 2, UP + 1, 8 + i / 3 * 4 - i / 3 / 2), Blocks.SEA_LANTERN.defaultBlockState());
				}
			} else if (t == 110) {
				crowd(level, ship);
				List<Monster> aboard = inside(test, ship, corner, Monster.class, hold);
				check(test, aboard.isEmpty(), "при фонарях завелись %s", aboard);
				level.getEntitiesOfClass(Monster.class, ship.bounds().inflate(4)).forEach(Entity::discard);
				leave(player);
				test.succeed();
			}
		});
	}

	/** Спавнер на корабле работает, как на земле: выходят из него на ту же палубу, и больше положенного разом их рядом не бывает. */
	@GameTest(structure = WIDE, maxTicks = 220, skyAccess = true)
	public void a_spawner_works_aboard(GameTestHelper test) {
		open(test);
		fill(test, 6, 3, 6, 17, 3, 17, Blocks.OAK_PLANKS);
		fill(test, 6, 4, 6, 17, 4, 17, Blocks.OAK_FENCE);
		fill(test, 7, 4, 7, 16, 4, 16, Blocks.AIR);
		BlockPos at = test.absolutePos(new BlockPos(12, 4, 12));
		ServerLevel level = test.getLevel();
		level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack().withSuppressedOutput(),
				"setblock %d %d %d spawner{Delay:1s,MinSpawnDelay:5s,MaxSpawnDelay:6s,SpawnCount:3s,SpawnRange:3s,MaxNearbyEntities:6s,RequiredPlayerRange:16s,SpawnData:{entity:{id:\"minecraft:pig\"},custom_spawn_rules:{block_light_limit:[0,15],sky_light_limit:[0,15]}}}"
						.formatted(at.getX(), at.getY(), at.getZ()));
		check(test, level.getBlockState(at).is(Blocks.SPAWNER), "спавнер не поставился");
		ServerConstruct ship = launch(test, 6, 3, 6);
		ServerPlayer player = guest(test, GameType.CREATIVE);
		put(player, test.absoluteVec(new Vec3(12, 10, 12)));
		AABB deck = new AABB(6.5, 3.9, 6.5, 17.5, 6, 17.5);
		BlockPos corner = inYard(test, ship, 0, 0, 0);
		live(test, ship, t -> {
			steer(test, ship, Vec3.ZERO, new Vec3(0, t < 100 ? 0 : 0.4, 0));
			if (t == 90) {
				check(test, !inside(test, ship, corner, Pig.class, deck).isEmpty(), "спавнер никого не выпустил");
			} else if (t == 200) {
				List<Pig> pigs = inside(test, ship, corner, Pig.class, deck);
				check(test, pigs.size() >= 4 && pigs.size() <= 9, "свиней на палубе %d", pigs.size());
				check(test, level.getEntitiesOfClass(Pig.class, column(test)).size() == pigs.size(), "кто-то вышел мимо палубы");
				pigs.forEach(pig -> check(test, Ride.host(pig) == ship, "%s не на корабле", pig));
				pigs.forEach(Entity::discard);
				leave(player);
				test.succeed();
			}
		});
	}
}
