package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.assemble;
import static dev.dragonfly.gametest.Shipyard.born;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.enter;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.guest;
import static dev.dragonfly.gametest.Shipyard.knock;
import static dev.dragonfly.gametest.Shipyard.leave;
import static dev.dragonfly.gametest.Shipyard.near;
import static dev.dragonfly.gametest.Shipyard.put;
import static dev.dragonfly.gametest.Shipyard.steer;
import static dev.dragonfly.gametest.Shipyard.voyage;

import com.mojang.authlib.GameProfile;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Attached;
import dev.dragonfly.entity.Figure;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.yard.Broom;
import dev.dragonfly.yard.Yard;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.config.PrepareSpawnTask;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Корабли на диске: уходят туда вместе со всеми, кто на них, и возвращаются такими же. */
public class SaveTest {
	/** Так далеко от клеток чанки держит только сам корабль. */
	private static final int FAR = 1000, FARTHER = 1500, FARTHEST = 2000, LONELY = 2500;

	/** Где кто-то на корабле и куда повёрнут — в осях корабля. */
	private record Place(Vec3 at, float yaw, float pitch) {
		static Place of(ServerConstruct ship, Entity entity) {
			// рамки и узлы живут во дворе, остальные — в мире
			Vec3 at = Yard.contains(entity.getX()) ? entity.position() : Figure.sole(ship, entity);
			return new Place(at.subtract(Vec3.atLowerCornerOf(ship.zero)), entity.getYRot(), entity.getXRot());
		}
	}

	/** Место для верфи вдали от клеток: пока {@code open}, мир там живёт сам по себе. */
	private static void port(GameTestHelper test, int z, boolean open) {
		quay(test, z).forEach(chunk -> test.getLevel().setChunkForced(chunk.x, chunk.z, open));
	}

	private static List<ChunkPos> quay(GameTestHelper test, int z) {
		return ChunkPos.rangeClosed(new ChunkPos(test.absolutePos(new BlockPos(1, 0, z + 1))), new ChunkPos(test.absolutePos(new BlockPos(7, 0, z + 7)))).toList();
	}

	private static void ready(GameTestHelper test, int z) {
		check(test, quay(test, z).stream().allMatch(chunk -> test.getLevel().areEntitiesLoaded(chunk.toLong())), "место ещё не загружено");
	}

	/** Корабль 7×7 с сундуком, забором, рамкой и рельсом. Он висит в воздухе в стороне {@code z} от клетки. */
	private static ServerConstruct ship(GameTestHelper test, int y, int z) {
		fill(test, 1, y, z + 1, 7, y, z + 7, Blocks.OAK_PLANKS);
		test.setBlock(1, y + 1, z + 1, Blocks.CHEST);
		test.getBlockEntity(new BlockPos(1, y + 1, z + 1), BaseContainerBlockEntity.class).setItem(3, new ItemStack(Items.DIAMOND, 5));
		test.setBlock(7, y + 1, z + 1, Blocks.OAK_FENCE);
		test.setBlock(4, y + 1, z + 1, Blocks.POWERED_RAIL);
		ItemFrame frame = new ItemFrame(test.getLevel(), test.absolutePos(new BlockPos(7, y + 1, z + 7)), Direction.UP);
		frame.setItem(new ItemStack(Items.CLOCK));
		test.getLevel().addFreshEntity(frame);
		return assemble(test, 1, y, z + 1, 7, y + 1, z + 7);
	}

	/** Клетка над палубой у её края: у сундука и забора {@code z} одинаков. */
	private static BlockPos corner(ServerConstruct ship, int x) {
		return BlockPos.containing(ship.box().getMinPosition()).offset(ship.zero).offset(x, 1, 0);
	}

	private static BlockPos fence(ServerConstruct ship) {
		return corner(ship, 6);
	}

	/** Куда он смотрит по палубе: стоит он прямо, как бы она ни кренилась. */
	private static Vec3 heading(ServerConstruct ship, Entity entity) {
		return ship.frame().turnIn(entity.getLookAngle()).multiply(1, 0, 1).normalize();
	}

	/** Сажает на палубу по одному из каждого рода. Корабль ещё стоит там, где его собрали. */
	private static Map<String, UUID> board(GameTestHelper test, ServerConstruct ship, int y, int z) {
		ServerLevel level = test.getLevel();
		Map<String, Entity> crew = new LinkedHashMap<>();
		crew.put("свинья", test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(3.3, y + 1, z + 3.6)));
		Mob leashed = test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(6.5, y + 1, z + 3.5));
		leashed.setLeashedTo(LeashFenceKnotEntity.getOrCreateKnot(level, fence(ship)), true);
		crew.put("свинья на поводке", leashed);
		Mob idle = test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(5.4, y + 1, z + 5.2));
		idle.setNoAi(true);
		crew.put("свинья без воли", idle);
		crew.put("стойка", test.spawn(EntityType.ARMOR_STAND, new Vec3(1.6, y + 1, z + 3.2)));
		crew.put("вагонетка", test.spawn(EntityType.MINECART, new Vec3(4.5, y + 1.0625, z + 1.5)));
		Entity boat = test.spawn(EntityType.OAK_BOAT, new Vec3(3, y + 1, z + 5.7));
		Mob chicken = test.spawnWithNoFreeWill(EntityType.CHICKEN, new Vec3(3, y + 1, z + 5.7));
		check(test, chicken.startRiding(boat), "курица не села в лодку");
		crew.put("лодка", boat);
		crew.put("курица в лодке", chicken);
		Vec3 drop = test.absoluteVec(new Vec3(5.2, y + 1.2, z + 2.4));
		ItemEntity item = new ItemEntity(level, drop.x, drop.y, drop.z, new ItemStack(Items.EMERALD, 3), 0, 0, 0);
		level.addFreshEntity(item);
		crew.put("предмет", item);
		Vec3 shot = test.absoluteVec(new Vec3(5.5, y + 2.5, z + 6.5));
		Arrow arrow = new Arrow(level, shot.x, shot.y, shot.z, new ItemStack(Items.ARROW), null);
		arrow.setDeltaMovement(0.2, -1.5, 0.1);
		level.addFreshEntity(arrow);
		crew.put("стрела", arrow);
		crew.put("рамка", Attached.within(level, ship.box().inflate(1).move(ship.zero)).stream().filter(ItemFrame.class::isInstance).findFirst().orElseThrow());
		Map<String, UUID> ids = new LinkedHashMap<>();
		crew.forEach((name, entity) -> ids.put(name, entity.getUUID()));
		return ids;
	}

	private static Map<String, Place> places(GameTestHelper test, ServerConstruct ship, Map<String, UUID> crew) {
		Map<String, Place> places = new LinkedHashMap<>();
		crew.forEach((name, uuid) -> {
			Entity entity = test.getLevel().getEntity(uuid);
			check(test, entity != null, "%s: в мире её нет", name);
			places.put(name, Place.of(ship, entity));
		});
		return places;
	}

	private static @Nullable ServerConstruct find(ServerLevel level, UUID uuid) {
		return ServerConstructs.of(level).all().stream().filter(ship -> ship.uuid.equals(uuid) && ship.embodied()).findFirst().orElse(null);
	}

	/** Кто записан на диск в этом чанке и где он там. */
	private static Map<UUID, Vec3> stored(ServerLevel level, long column) {
		Map<UUID, Vec3> all = new HashMap<>();
		((EntityStorage) level.entityManager.permanentStorage).simpleRegionStorage.read(new ChunkPos(column)).join()
				.ifPresent(tag -> tag.getListOrEmpty("Entities").forEach(one -> read(one, all)));
		return all;
	}

	private static void read(Tag tag, Map<UUID, Vec3> all) {
		CompoundTag entity = (CompoundTag) tag;
		all.put(entity.read("UUID", UUIDUtil.CODEC).orElseThrow(), entity.read("Pos", Vec3.CODEC).orElseThrow());
		entity.getListOrEmpty("Passengers").forEach(one -> read(one, all));
	}

	/** Чанки мира под кораблём и вокруг него. */
	private static List<Long> below(ServerConstruct ship) {
		List<Long> chunks = new ArrayList<>();
		ChunkPos.rangeClosed(new ChunkPos(BlockPos.containing(ship.bounds().getCenter())), 2).forEach(chunk -> chunks.add(chunk.toLong()));
		return chunks;
	}

	/** Никого рядом нет — корабль уходит на диск. Кто-то подошёл — корабль на месте, и на нём все, кто был. */
	@GameTest(maxTicks = 900)
	public void a_ship_rests_with_its_crew(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		port(test, FAR, true);
		ServerConstruct[] built = {null};
		Map<String, UUID> crew = new LinkedHashMap<>();
		Map<String, Place> places = new LinkedHashMap<>(), arrived = new LinkedHashMap<>();
		List<Long> columns = new ArrayList<>(), below = new ArrayList<>();
		ServerPlayer[] player = {null};
		test.startSequence()
				.thenWaitUntil(() -> ready(test, FAR))
				.thenExecute(() -> built[0] = ship(test, 60, FAR))
				.thenWaitUntil(() -> check(test, born(built[0]), "ещё не собран"))
				.thenExecute(() -> crew.putAll(board(test, built[0], 60, FAR)))
				.thenExecuteFor(50, () -> steer(test, built[0], new Vec3(1, 1, 0.5), new Vec3(0.05, 0.6, 0)))
				.thenExecute(() -> port(test, FAR, false))
				.thenWaitUntil(() -> {
					ServerConstruct ship = built[0];
					boolean here = find(level, ship.uuid) == ship;
					if (here) {
						places.putAll(places(test, ship, crew));
						columns.clear();
						columns.addAll(ship.columns());
						below.clear();
						below.addAll(below(ship));
					}
					check(test, !here, "ещё не на диске");
				})
				.thenWaitUntil(() -> check(test, Broom.idle(level, columns), "ещё не выгружен"))
				.thenExecute(() -> {
					crew.forEach((name, uuid) -> check(test, level.getEntity(uuid) == null, "%s: корабля нет, а в мире кто-то остался", name));
					Map<UUID, Vec3> aboard = new HashMap<>(), ashore = new HashMap<>();
					columns.forEach(column -> aboard.putAll(stored(level, column)));
					below.forEach(column -> ashore.putAll(stored(level, column)));
					crew.forEach((name, uuid) -> check(test, aboard.containsKey(uuid) && !ashore.containsKey(uuid), "%s: на корабле %s, на берегу %s", name, aboard.get(uuid), ashore.get(uuid)));
					player[0] = guest(test, GameType.CREATIVE);
					// отсюда корабль видно, а мир под ним ещё не тикает
					put(player[0], built[0].bounds().getCenter().add(24, 2, 0));
					level.getChunkSource().move(player[0]);
					Shipyard.MORNING.add(() -> {
						ServerConstruct back = find(level, built[0].uuid);
						if (back != null) {
							crew.forEach((name, uuid) -> arrived.put(name, Place.of(back, level.getEntity(uuid))));
						}
						return back != null;
					});
				})
				.thenWaitUntil(() -> {
					player[0].connection.tick();
					check(test, find(level, built[0].uuid) != null, "ещё не вернулся");
				})
				.thenExecute(() -> {
					ServerConstruct ship = built[0], back = find(level, ship.uuid);
					check(test, back != ship && back.plot == ship.plot, "вернулся не с диска");
					check(test, back.frame().pose().equals(ship.frame().pose()), "стоял %s, вернулся %s", ship.frame().pose(), back.frame().pose());
					near(test, "скорость", 0, back.velocity().distanceTo(ship.velocity()), 1e-5);
					near(test, "вращение", 0, back.spin().distanceTo(ship.spin()), 1e-5);
					check(test, ship.velocity().length() > 1 && ship.spin().length() > 0.3, "корабль стоял, и проверить скорость не вышло");
					// сидящего игра ставит на место, когда тикает тот, на ком он сидит
					arrived.remove("курица в лодке");
					same(test, arrived, places, 0.003);
					check(test, level.getEntity(crew.get("курица в лодке")).getVehicle() == level.getEntity(crew.get("лодка")), "курица выпала из лодки");
					check(test, level.getEntity(crew.get("рамка")) instanceof ItemFrame frame && frame.getItem().is(Items.CLOCK), "рамка пуста");
					check(test, level.getEntity(crew.get("стрела")) instanceof Arrow arrow && arrow.isInGround(), "стрела выпала из палубы");
					aboard(test, back, crew);
					check(test, level.getBlockEntity(corner(back, 0)) instanceof BaseContainerBlockEntity box && box.getItem(3).getCount() == 5, "сундук пуст: %s", level.getBlockEntity(corner(back, 0)));
				})
				.thenExecuteFor(30, () -> {
					player[0].connection.tick();
					ServerConstruct back = find(level, built[0].uuid);
					check(test, !back.live() && back.frame().pose().equals(built[0].frame().pose()), "корабль ожил раньше мира под ним");
					aboard(test, back, crew);
				})
				.thenExecute(() -> {
					put(player[0], built[0].bounds().getCenter().add(0, 5, 0));
					level.getChunkSource().move(player[0]);
				})
				.thenWaitUntil(() -> {
					player[0].connection.tick();
					check(test, find(level, built[0].uuid).live(), "ещё не ожил");
				})
				.thenExecuteFor(30, () -> {
					player[0].connection.tick();
					steer(test, find(level, built[0].uuid), new Vec3(1, 1, 0.5), new Vec3(0, 0.6, 0));
				})
				.thenExecute(() -> {
					// он снова плывёт, и все по-прежнему на нём
					ServerConstruct back = find(level, built[0].uuid);
					Map<String, Place> later = places(test, back, crew);
					Mob leashed = (Mob) level.getEntity(crew.get("свинья на поводке"));
					check(test, leashed.getLeashHolder() instanceof LeashFenceKnotEntity knot && knot.getPos().equals(fence(back)), "поводок держит %s", leashed.getLeashHolder());
					near(test, "стрела", 0, later.get("стрела").at.distanceTo(places.get("стрела").at), 0.003);
					later.forEach((name, place) -> near(test, name, places.get(name).at.y, place.at.y, 0.2));
					leave(player[0]);
				})
				.thenSucceed();
	}

	private static void aboard(GameTestHelper test, ServerConstruct ship, Map<String, UUID> crew) {
		crew.forEach((name, uuid) -> {
			Entity entity = test.getLevel().getEntity(uuid);
			check(test, entity != null && (name.equals("рамка") || Ride.host(entity) == ship), "%s: не на корабле, а %s", name, entity);
		});
	}

	private static void same(GameTestHelper test, Map<String, Place> was, Map<String, Place> now, double error) {
		was.forEach((name, place) -> {
			Place after = now.get(name);
			near(test, name + ": место " + place.at + " и " + after.at, 0, after.at.distanceTo(place.at), error);
			near(test, name + ": поворот", 0, Mth.wrapDegrees(after.yaw - place.yaw), 0.05);
			near(test, name + ": наклон", 0, after.pitch - place.pitch, 0.05);
		});
	}

	/** Мир записывают на ходу: команда лежит на диске вместе с кораблём и больше нигде, а на палубе никто не шелохнулся. */
	@GameTest(structure = WIDE, maxTicks = 100, skyAccess = true)
	public void a_save_writes_the_crew_with_the_ship(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		ServerConstruct ship = ship(test, 3, 8);
		Map<String, UUID> crew = new LinkedHashMap<>();
		voyage(test, ship, t -> {
			if (t == 1) {
				crew.putAll(board(test, ship, 3, 8));
			} else if (t == 40 || t == 45) {
				Map<String, Place> before = places(test, ship, crew);
				level.save(null, t == 45, false);
				same(test, before, places(test, ship, crew), 0);
				Map<UUID, Vec3> aboard = new HashMap<>(), ashore = new HashMap<>();
				ship.columns().forEach((long column) -> aboard.putAll(stored(level, column)));
				below(ship).forEach(column -> ashore.putAll(stored(level, column)));
				crew.forEach((name, uuid) -> {
					check(test, aboard.containsKey(uuid) && !ashore.containsKey(uuid), "%s: на корабле %s, на берегу %s", name, aboard.get(uuid), ashore.get(uuid));
					if (!level.getEntity(uuid).isPassenger()) {
						// сидящему игра пишет место того, на ком он сидит
						near(test, name + ": место на диске", 0, aboard.get(uuid).subtract(Vec3.atLowerCornerOf(ship.zero)).distanceTo(before.get(name).at), 1e-6);
					}
				});
			} else if (t == 50) {
				test.succeed();
			}
		});
	}

	/** Вышел с корабля, а тот уплыл и повернулся. Вошёл — на том же месте палубы и смотрит туда же. */
	@GameTest(structure = WIDE, maxTicks = 200, skyAccess = true)
	public void a_player_returns_to_a_ship_that_sailed(GameTestHelper test) {
		returns(test, false);
	}

	/** То же, но сидел в лодке: она выходит из игры и возвращается вместе с ним. */
	@GameTest(structure = WIDE, maxTicks = 200, skyAccess = true)
	public void a_player_returns_in_his_boat(GameTestHelper test) {
		returns(test, true);
	}

	private static void returns(GameTestHelper test, boolean boating) {
		ServerLevel level = test.getLevel();
		ServerConstruct ship = ship(test, 3, 8);
		ServerPlayer[] player = {null};
		Entity[] boat = {null};
		Place[] left = {null};
		Vec3[] was = {null};
		PrepareSpawnTask[] task = {null};
		int[] entered = {0};
		voyage(test, ship, t -> {
			if (t == 1) {
				player[0] = guest(test, GameType.SURVIVAL);
				put(player[0], test.absoluteVec(new Vec3(5.3, 4, 13.4)));
				player[0].setYRot(70);
				if (boating) {
					boat[0] = test.spawn(EntityType.OAK_BOAT, new Vec3(5.3, 4, 13.4));
					check(test, player[0].startRiding(boat[0]), "не сел в лодку");
				}
			} else if (t < 30) {
				player[0].connection.tick();
			} else if (t == 30) {
				check(test, Ride.host(player[0].getRootVehicle()) == ship, "до выхода он не на корабле");
				left[0] = Place.of(ship, player[0].getRootVehicle());
				was[0] = heading(ship, player[0]);
				leave(player[0]);
				check(test, !boating || level.getEntity(boat[0].getUUID()) == null, "лодка осталась без него");
			} else if (t == 70) {
				task[0] = knock(test, player[0].getGameProfile());
			} else if (t > 70 && entered[0] == 0 && Shipyard.answered(task[0])) {
				entered[0] = t;
				player[0] = enter(task[0], player[0].getGameProfile());
				Entity rides = player[0].getRootVehicle();
				check(test, boating == (rides != player[0]), "в лодке: %s", rides);
				Construct host = Ride.host(rides);
				check(test, host == ship, "вошёл в %s, а корабль у %s", player[0].position(), ship.bounds());
				near(test, "место", 0, Place.of(ship, rides).at.distanceTo(left[0].at), 0.01);
				near(test, "взгляд", 0, was[0].distanceTo(heading(ship, player[0])), 0.06);
			} else if (entered[0] != 0) {
				player[0].connection.tick();
				if (t == entered[0] + 20) {
					Entity rides = player[0].getRootVehicle();
					near(test, "место через секунду", 0, Place.of(ship, rides).at.distanceTo(left[0].at), 0.05);
					leave(player[0]);
					test.succeed();
				}
			}
		});
	}

	/** Вышел последним, и корабль ушёл на диск. Вошёл — сперва поднимается корабль, потом на нём появляется игрок. */
	@GameTest(maxTicks = 900)
	public void a_player_returns_to_a_resting_ship(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		port(test, FARTHER, true);
		ServerConstruct[] built = {null};
		ServerPlayer[] player = {null};
		Place[] left = {null};
		List<Long> columns = new ArrayList<>();
		PrepareSpawnTask[] task = {null};
		GameProfile[] profile = {null};
		test.startSequence()
				.thenWaitUntil(() -> ready(test, FARTHER))
				.thenExecute(() -> built[0] = ship(test, 60, FARTHER))
				.thenWaitUntil(() -> check(test, born(built[0]), "ещё не собран"))
				.thenExecute(() -> {
					player[0] = guest(test, GameType.SURVIVAL);
					put(player[0], test.absoluteVec(new Vec3(4.5, 61, FARTHER + 4.5)));
					level.getChunkSource().move(player[0]);
					port(test, FARTHER, false);
				})
				.thenExecuteFor(40, () -> {
					player[0].connection.tick();
					steer(test, built[0], new Vec3(0.5, 1, 0), new Vec3(0, 0.6, 0));
				})
				.thenExecute(() -> {
					ServerConstruct ship = built[0];
					check(test, Ride.host(player[0]) == ship, "до выхода он не на корабле");
					left[0] = Place.of(ship, player[0]);
					profile[0] = player[0].getGameProfile();
					leave(player[0]);
					columns.addAll(ship.columns());
				})
				.thenWaitUntil(() -> check(test, find(level, built[0].uuid) == null && Broom.idle(level, columns), "ещё не на диске"))
				.thenExecute(() -> task[0] = knock(test, profile[0]))
				.thenWaitUntil(() -> check(test, Shipyard.answered(task[0]), "ещё не готов"))
				.thenExecute(() -> {
					player[0] = enter(task[0], profile[0]);
					ServerConstruct back = find(level, built[0].uuid);
					check(test, back != null && Ride.host(player[0]) == back, "вошёл в %s, а корабль — %s", player[0].position(), back);
					near(test, "место", 0, Place.of(back, player[0]).at.distanceTo(left[0].at), 0.01);
				})
				.thenExecuteFor(20, () -> {
					player[0].connection.tick();
					steer(test, find(level, built[0].uuid), new Vec3(0.5, 1, 0), new Vec3(0, 0.6, 0));
				})
				.thenExecute(() -> {
					near(test, "место через секунду", 0, Place.of(find(level, built[0].uuid), player[0]).at.distanceTo(left[0].at), 0.05);
					leave(player[0]);
				})
				.thenSucceed();
	}

	/** Полежал корабль на диске — лампа и после этого светит далеко за борт, туда, где чанков у корабля нет. */
	@GameTest(maxTicks = 900)
	public void lamps_shine_after_a_rest(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		port(test, LONELY, true);
		ServerConstruct[] built = {null};
		BlockPos far = test.absolutePos(new BlockPos(4, 61, LONELY - 6));
		List<Long> columns = new ArrayList<>();
		CompletableFuture<?>[] lit = {null};
		test.startSequence()
				.thenWaitUntil(() -> ready(test, LONELY))
				.thenExecute(() -> {
					fill(test, 3, 60, LONELY + 3, 5, 60, LONELY + 5, Blocks.OAK_PLANKS);
					test.setBlock(4, 61, LONELY + 4, Blocks.LANTERN);
					built[0] = assemble(test, 3, 60, LONELY + 3, 5, 61, LONELY + 5);
				})
				.thenWaitUntil(() -> check(test, born(built[0]), "ещё не собран"))
				.thenExecute(() -> {
					ServerConstructs.of(level).pin(built[0], true);
					columns.addAll(built[0].columns());
					lit[0] = SkyTest.lit(level, far);
				})
				.thenWaitUntil(() -> check(test, lit[0].isDone(), "свет ещё считается"))
				.thenExecute(() -> {
					near(test, "света до диска", 5, level.getBrightness(LightLayer.BLOCK, far), 0);
					port(test, LONELY, false);
				})
				.thenWaitUntil(() -> check(test, find(level, built[0].uuid) == null && Broom.idle(level, columns), "ещё не на диске"))
				.thenExecute(() -> {
					check(test, ServerConstructs.of(level).summon(built[0].uuid, true) != null, "не вернулся");
					lit[0] = SkyTest.lit(level, far);
				})
				.thenWaitUntil(() -> {
					// пока его зовут, он не уйдёт обратно
					ServerConstructs.of(level).summon(built[0].uuid, true);
					check(test, lit[0].isDone(), "свет ещё считается");
				})
				.thenExecute(() -> near(test, "света после диска", 5, level.getBrightness(LightLayer.BLOCK, far), 0))
				.thenSucceed();
	}

	/** Кровать — на корабле, который ушёл на диск, пока игрок гулял по берегу. Погибнув, он возрождается на палубе. */
	@GameTest(maxTicks = 900)
	public void a_resting_ship_is_still_home(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		port(test, FARTHEST, true);
		ServerConstruct[] built = {null};
		ServerPlayer[] player = {null};
		BlockPos[] bed = {null};
		List<Long> columns = new ArrayList<>();
		test.startSequence()
				.thenWaitUntil(() -> ready(test, FARTHEST))
				.thenExecute(() -> {
					BlockState half = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.EAST);
					test.setBlock(3, 61, FARTHEST + 4, half);
					test.setBlock(4, 61, FARTHEST + 4, half.setValue(BedBlock.PART, BedPart.HEAD));
					built[0] = ship(test, 60, FARTHEST);
				})
				.thenWaitUntil(() -> check(test, born(built[0]), "ещё не собран"))
				.thenExecute(() -> {
					bed[0] = Shipyard.inYard(test, built[0], 4, 61, FARTHEST + 4);
					columns.addAll(built[0].columns());
					player[0] = guest(test, GameType.SURVIVAL);
					put(player[0], test.absoluteVec(new Vec3(4.5, 2, 4.5)));
					player[0].setRespawnPosition(new ServerPlayer.RespawnConfig(LevelData.RespawnData.of(level.dimension(), bed[0], 0, 0), false), false);
				})
				.thenExecuteFor(20, () -> steer(test, built[0], new Vec3(0.5, 1, 0), new Vec3(0.3, 0.6, 0)))
				.thenExecute(() -> port(test, FARTHEST, false))
				.thenWaitUntil(() -> check(test, find(level, built[0].uuid) == null && Broom.idle(level, columns), "ещё не на диске"))
				.thenExecute(() -> {
					player[0] = level.getServer().getPlayerList().respawn(player[0], false, Entity.RemovalReason.KILLED);
					player[0].connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
					Shipyard.accept(player[0]);
				})
				.thenExecuteFor(20, () -> {
					player[0].connection.tick();
					ServerConstruct back = find(level, built[0].uuid);
					check(test, back != null, "корабль за игроком не вернулся");
					check(test, back.frame().upright() < 0.99, "корабль не накренился: %.3f", back.frame().upright());
					steer(test, back, Vec3.ZERO, Vec3.ZERO);
					Vec3 at = Figure.sole(back, player[0]);
					check(test, Ride.host(player[0]) == back && at.distanceTo(Vec3.atBottomCenterOf(bed[0])) < 3, "возродился в %s, а кровать в %s", at, bed[0]);
					near(test, "стоит на палубе", bed[0].getY(), at.y, 0.01);
				})
				.thenExecute(() -> leave(player[0]))
				.thenSucceed();
	}
}
