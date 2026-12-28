package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.near;
import static dev.dragonfly.gametest.Shipyard.play;

import com.mojang.serialization.Codec;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.Blueprint;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.ConstructData;
import dev.dragonfly.api.ConstructEvents;
import dev.dragonfly.api.Protection;
import dev.dragonfly.api.physics.Body;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/** Что моды могут сделать с конструкцией и что о ней услышат. Внутрь Dragon Fly проверка заглядывает, только чтобы за собой убрать. */
public class ApiTest {
	private static final double FALL = 9.81;
	private static final ConstructData<Integer> HITS = ConstructData.create(id("hits"), Codec.INT, 0).inherited();
	private static final ConstructData<String> NAME = ConstructData.create(id("name"), Codec.STRING, null);
	/** С этим блоком постройку собирать и делить нельзя. */
	private static final Block BANNED = Blocks.CRYING_OBSIDIAN;
	/** Этот блок вместо того, чтобы разбиться, становится булыжником. */
	private static final Block TOUGH = Blocks.CYAN_STAINED_GLASS;
	/** Приметный блок полегче: вокруг тяжёлого конца палка вертелась бы, задевая стены. */
	private static final Block MARK = Blocks.RED_WOOL;
	/** На постройку с этим блоком сразу записывают, откуда она взялась. */
	private static final Block SIGNED = Blocks.CHISELED_TUFF;
	/** Этот — под защитой, пока она включена. */
	private static final Block GUARDED = Blocks.LIME_STAINED_GLASS;
	private static boolean guard = true;

	/** Что моды услышали о каждой конструкции, по порядку. */
	private static final Map<UUID, List<String>> HEARD = new HashMap<>();
	private static final Map<UUID, List<ConstructEvents.Hit>> KNOCKS = new HashMap<>();
	private static final Map<UUID, Integer> TICKS = new HashMap<>();
	/** Что было записано на каждой, когда о ней сказали в первый раз. */
	private static final Map<UUID, String> BORN = new HashMap<>();
	/** Эти сажать хозяин не разрешил. */
	private static final Set<UUID> LOCKED = new HashSet<>();
	/** Блоки, адреса которых кто-то в мире помнит. */
	private static final Map<Object, BlockPos> KNOWN = new HashMap<>();

	static {
		ConstructEvents.APPEARED.register((construct, origin) -> hear(construct, origin.name() + (construct.exists() && size(construct) > 0 ? "" : " пустой")));
		ConstructEvents.APPEARED.register((construct, origin) -> BORN.putIfAbsent(construct.uuid(), String.valueOf(construct.get(NAME))));
		ConstructEvents.GONE.register((construct, reason) -> hear(construct, reason.name() + (construct.exists() ? " живым" : "")));
		ConstructEvents.PARTED.register((whole, piece) -> hear(whole, "расстался с " + piece.uuid()));
		ConstructEvents.TICK.register(construct -> TICKS.merge(construct.uuid(), 1, Integer::sum));
		ConstructEvents.HIT.register(hit -> hit.constructs().forEach(one -> KNOCKS.computeIfAbsent(one.uuid(), id -> new ArrayList<>()).add(hit)));
		ConstructEvents.SMASH.register(smash -> {
			if (smash.state().is(TOUGH) && smash.construct() != null) {
				hear(smash.construct(), "разбился");
				smash.level().setBlockAndUpdate(smash.pos(), Blocks.COBBLESTONE.defaultBlockState());
			}
		});
		ConstructEvents.PROTECT.register((level, section, protection) -> {
			if (guard) {
				protection.where(pos -> level.getBlockState(pos).is(GUARDED));
			}
		});
		ConstructEvents.ASSEMBLE.register(request -> request.forEachBlock(pos -> {
			if (request.level().getBlockState(pos).is(BANNED)) {
				request.refuse(Component.literal(request.from() == null ? "собирать нельзя" : "делить нельзя"));
			} else if (request.level().getBlockState(pos).is(SIGNED)) {
				request.set(NAME, request.from() == null ? "собрана" : "отделена от " + request.from().get(NAME));
			}
		}));
		ConstructEvents.GRAB.register((player, construct) -> !LOCKED.contains(construct.uuid()));
		ConstructEvents.RELOCATED.register((level, moved) -> KNOWN.replaceAll((who, pos) -> moved.apply(pos)));
	}

	private static Identifier id(String name) {
		return Identifier.fromNamespaceAndPath("dragonfly-test", name);
	}

	private static void hear(Construct construct, String what) {
		HEARD.computeIfAbsent(construct.uuid(), id -> new ArrayList<>()).add(what);
	}

	private static void heard(GameTestHelper test, Construct construct, String... what) {
		check(test, List.of(what).equals(HEARD.get(construct.uuid())), "моды услышали %s, а не %s", HEARD.get(construct.uuid()), List.of(what));
	}

	private interface Built {
		Construct build() throws AssemblyException;
	}

	private static ServerConstruct built(GameTestHelper test, Built how) {
		try {
			return Shipyard.adopt(test, (ServerConstruct) how.build());
		} catch (AssemblyException refused) {
			throw test.assertionException(refused.reason());
		}
	}

	/** Спускает всё, что связано с этим блоком, и пусть оно пока висит. */
	private static ServerConstruct afloat(GameTestHelper test, int x, int y, int z) {
		ServerConstruct ship = built(test, () -> Construct.launch(test.getLevel(), test.absolutePos(new BlockPos(x, y, z))));
		ship.body().setGravity(0);
		return ship;
	}

	private static @Nullable String refusal(Built how) {
		try {
			how.build();
			return null;
		} catch (AssemblyException refused) {
			return refused.reason().getString();
		}
	}

	private static int size(Construct construct) {
		int[] size = {0};
		construct.forEachBlock((pos, state) -> size[0]++);
		return size[0];
	}

	/** Где на ней такой блок; {@code null} — его нет. */
	private static @Nullable BlockPos find(Construct construct, Block block) {
		BlockPos[] found = {null};
		construct.forEachBlock((pos, state) -> found[0] = state.is(block) ? pos.immutable() : found[0]);
		return found[0];
	}

	/** Где во дворе этот блок мира, пока она не сдвинулась. */
	private static BlockPos aboard(GameTestHelper test, Construct construct, int x, int y, int z) {
		return construct.toYard(test.absolutePos(new BlockPos(x, y, z)));
	}

	private static void same(GameTestHelper test, String what, Vec3 expected, Vec3 actual, double error) {
		check(test, expected.distanceTo(actual) <= error, "%s: ждали %s, вышло %s", what, expected, actual);
	}

	private static int dropped(GameTestHelper test, Item item) {
		return test.getLevel().getEntitiesOfClass(ItemEntity.class, Shipyard.column(test), one -> one.getItem().is(item)).stream().mapToInt(one -> one.getItem().getCount()).sum();
	}

	private static void put(GameTestHelper test, int x, int y, int z, Block block, ItemStack what) {
		test.setBlock(x, y, z, block);
		test.getBlockEntity(new BlockPos(x, y, z), BaseContainerBlockEntity.class).setItem(0, what);
	}

	// где что

	/** У каждого места на корабле два адреса, и как бы он ни повернулся, по одному найдётся другой. */
	@GameTest(maxTicks = 60, skyAccess = true)
	public void every_place_aboard_has_two_addresses(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 2, 3, 2, 5, 3, 4, Blocks.OAK_PLANKS);
		test.setBlock(5, 4, 4, Blocks.GOLD_BLOCK);
		ServerConstruct ship = afloat(test, 2, 3, 2);
		Mob pig = test.spawnWithNoFreeWill(EntityType.PIG, new Vec3(3.5, 4, 3.5));
		live(test, ship, t -> {
			Body body = ship.body();
			if (t == 5) {
				body.setVelocity(new Vec3(0.3, 0.5, 0.1));
				body.setSpin(new Vec3(4, 30, 0));
			} else if (t == 30) {
				BlockPos gold = find(ship, Blocks.GOLD_BLOCK);
				Vec3 there = ship.toWorld(gold);
				check(test, size(ship) == 13 && gold != null, "блоков %d", size(ship));
				check(test, Construct.at(level, gold) == ship && Construct.at(level, BlockPos.containing(there)) == null, "золото не на корабле");
				check(test, Construct.get(level, ship.uuid()) == ship && Construct.all(level).contains(ship) && !Construct.stored(level, ship.uuid()), "корабля не найти");
				check(test, ship.toYard(BlockPos.containing(there)).closerThan(gold, 1.5), "на месте золота — %s", ship.toYard(BlockPos.containing(there)));
				check(test, Construct.near(level, AABB.ofSize(there, 1, 1, 1)).equals(List.of(ship)), "рядом с золотом %s", Construct.near(level, AABB.ofSize(there, 1, 1, 1)));
				check(test, Construct.under(pig) == ship, "свинья едет с %s", Construct.under(pig));
				same(test, "туда и обратно", Vec3.atCenterOf(gold), ship.toYard(there), 1e-6);
				same(test, "по измерению", there, Construct.toWorld(level, gold), 0);
				same(test, "мир остаётся миром", there, Construct.toWorld(level, there), 0);
				Vec3 eye = there.add(40, -7, 12);
				Vector3f shown = ship.matrix(gold.west(3), eye).transformPosition(new Vector3f(3.5f, 0.5f, 0.5f));
				same(test, "матрица", there.subtract(eye), new Vec3(shown), 1e-4);
				Vec3 way = ship.turnToWorld(Direction.EAST);
				same(test, "направление", new Vec3(1, 0, 0), ship.turnToYard(way), 1e-9);
				check(test, way.x < 0.9, "корабль не повернулся: %s", way);
				same(test, "поворот", way, ship.turnToWorld(new Vec3(1, 0, 0)), 0);
				check(test, ship.bounds().contains(there) && ship.yard().contains(Vec3.atCenterOf(gold)), "золото вне коробок");
				Vec3 arm = there.subtract(body.center());
				same(test, "скорость края", body.velocity().add(body.spin().scale(Math.PI / 180).cross(arm)), ship.velocityAt(there), 1e-3);
				same(test, "скорость по адресу во дворе", ship.velocityAt(there), ship.velocityAt(Vec3.atCenterOf(gold)), 1e-6);
				same(test, "скорость корабля", body.velocity(), ship.velocity(), 0);
				pig.discard();
				test.succeed();
			}
		});
	}

	// данные

	/** Записанное едет с кораблём и переживает диск, а отвалившемуся куску достаётся только наследство. */
	@GameTest(maxTicks = 100, skyAccess = true)
	public void what_is_written_on_a_ship_stays_with_it(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 1, 3, 3, 6, 3, 3, Blocks.OAK_PLANKS);
		ServerConstruct ship = afloat(test, 1, 3, 3);
		Construct[] piece = {null};
		live(test, ship, t -> {
			if (t == 1) {
				check(test, ship.get(HITS) == 0 && ship.get(NAME) == null, "на новом корабле уже что-то записано");
				ship.set(HITS, 7);
				ship.set(NAME, "Стриж");
			} else if (t == 3) {
				piece[0] = built(test, () -> ship.split(List.of(aboard(test, ship, 5, 3, 3), aboard(test, ship, 6, 3, 3))));
				check(test, size(ship) == 4 && size(piece[0]) == 2, "разделился на %d и %d", size(ship), size(piece[0]));
				check(test, piece[0].get(HITS) == 7 && piece[0].get(NAME) == null, "куску досталось %s и %s", piece[0].get(HITS), piece[0].get(NAME));
				heard(test, ship, "ASSEMBLED", "расстался с " + piece[0].uuid());
				heard(test, piece[0], "PARTED");
			} else if (t == 6) {
				ServerConstructs.of(level).rest(ship);
				check(test, !ship.exists() && Construct.get(level, ship.uuid()) == null && Construct.stored(level, ship.uuid()), "корабль не на диске");
				check(test, ship.get(HITS) == 7, "старая ссылка забыла, что знала");
				ship.set(HITS, 100);
				ship.body().applyImpulse(new Vec3(1e6, 0, 0));
			} else if (t > 10 && t < 60) {
				Construct back = ServerConstructs.of(level).summon(ship.uuid(), true);
				if (back != null) {
					check(test, back.get(HITS) == 7 && "Стриж".equals(back.get(NAME)), "после диска на корабле %s и %s", back.get(HITS), back.get(NAME));
					check(test, back.body().gravity() == 0 && back.exists() && Construct.get(level, ship.uuid()) == back, "вернулся не таким");
					heard(test, back, "ASSEMBLED", "расстался с " + piece[0].uuid(), "STORED", "LOADED");
					test.succeed();
				}
			}
		});
	}

	/** Корабль, который лежит на диске, приходит сразу, как позовут: по любому его блоку или по номеру. А чего нет, того не дозовёшься. */
	@GameTest(maxTicks = 100, skyAccess = true)
	public void a_ship_comes_from_the_disk_when_called(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		BlockPos ground = test.absolutePos(new BlockPos(1, 0, 1));
		fill(test, 2, 3, 2, 4, 3, 4, Blocks.OAK_PLANKS);
		test.setBlock(3, 3, 3, MARK);
		ServerConstruct ship = afloat(test, 2, 3, 2);
		BlockPos mark = find(ship, MARK);
		Vec3 there = ship.toWorld(mark);
		Construct[] now = {ship};
		play(test, t -> {
			if (t == 5) {
				check(test, Construct.fetch(level, mark) == ship && Construct.fetch(level, ship.uuid()) == ship, "того, кто здесь, не дозваться");
				check(test, Construct.fetch(level, ground) == null && Construct.fetch(level, UUID.randomUUID()) == null, "пришёл тот, кого нет");
				check(test, Construct.aboard(mark) && !Construct.aboard(ground), "двор и мир перепутаны");
			}
			if (t == 5 || t == 30) {
				ServerConstructs.of(level).rest((ServerConstruct) now[0]);
				check(test, Construct.at(level, mark) == null && Construct.aboard(mark), "ушёл на диск вместе с адресом");
				same(test, "место на том, кого нет", Vec3.atCenterOf(mark), Construct.toWorld(level, mark), 0);
			}
			if (t == 5 || t == 50) {
				Construct back = t == 5 ? Construct.fetch(level, mark) : Construct.fetch(level, ship.uuid());
				check(test, back != null && back != now[0] && back.exists() && back.uuid().equals(ship.uuid()), "позвали, а пришёл %s", back);
				check(test, size(back) == 9 && Construct.at(level, mark) == back, "вернулся не весь");
				same(test, "место после диска", there, Construct.toWorld(level, mark), 1e-3);
				now[0] = back;
			}
			if (t == 60) {
				now[0].remove();
				check(test, Construct.fetch(level, mark) == null && Construct.fetch(level, ship.uuid()) == null && Construct.aboard(mark), "вернулся тот, кого больше нет");
				test.succeed();
			}
		});
	}

	// силы

	/** Сила в вес корабля держит его в воздухе, сила на краю — кренит, а момент закручивает по правилу правой руки. */
	@GameTest(maxTicks = 80, skyAccess = true)
	public void a_force_of_its_weight_holds_a_ship(GameTestHelper test) {
		fill(test, 1, 4, 3, 5, 4, 3, Blocks.STONE_BRICKS);
		test.setBlock(5, 4, 3, Blocks.GOLD_BLOCK);
		ServerConstruct ship = afloat(test, 1, 4, 3);
		double[] high = {0};
		live(test, ship, t -> {
			Body body = ship.body();
			double weight = body.mass() * FALL;
			if (t == 1) {
				high[0] = body.center().y;
				body.setGravity(1);
			}
			if (t <= 40) {
				body.applyForce(new Vec3(0, weight, 0));
			}
			if (t == 41) {
				near(test, "высота", high[0], body.center().y, 1e-3);
				same(test, "скорость", Vec3.ZERO, body.velocity(), 1e-3);
				same(test, "вращение", Vec3.ZERO, body.spin(), 1e-3);
				body.setGravity(0);
				body.applyForce(new Vec3(0, weight / 10, 0), find(ship, Blocks.GOLD_BLOCK));
			} else if (t == 42) {
				near(test, "толчок за край", FALL / 10 / 20, body.velocity().y, 1e-3);
				check(test, body.spin().z > 1 && Math.abs(body.spin().x) < 1e-3 && Math.abs(body.spin().y) < 1e-3, "за восточный край тянут вверх, а вращение %s", body.spin());
				body.setVelocity(Vec3.ZERO);
				body.setSpin(Vec3.ZERO);
				body.applyTorque(new Vec3(0, weight, 0));
			} else if (t == 43) {
				same(test, "момент не толкает", Vec3.ZERO, body.velocity(), 1e-3);
				check(test, body.spin().y > 1 && body.spin().horizontalDistance() < body.spin().y / 50, "крутят вокруг вертикали, а вращение %s", body.spin());
				test.succeed();
			}
		});
	}

	/** Импульс — это масса на скорость, а заданные скорости такие, какими их задали. */
	@GameTest(maxTicks = 60, skyAccess = true)
	public void speeds_are_what_they_were_told(GameTestHelper test) {
		fill(test, 2, 3, 2, 4, 3, 4, Blocks.STONE_BRICKS);
		ServerConstruct ship = afloat(test, 3, 3, 3);
		Vec3[] from = {null};
		live(test, ship, t -> {
			Body body = ship.body();
			if (t == 2) {
				body.applyImpulse(new Vec3(body.mass() * 0.5, body.mass() * 2, 0));
			} else if (t == 3) {
				same(test, "импульс в середину", new Vec3(0.5, 2, 0), body.velocity(), 1e-3);
				same(test, "и без вращения", Vec3.ZERO, body.spin(), 1e-2);
				body.setSpin(new Vec3(0, 90, 0));
				body.setVelocity(new Vec3(0, 1, 0));
				from[0] = body.center();
			} else if (t == 23) {
				same(test, "за секунду", from[0].add(0, 1, 0), body.center(), 1e-2);
				same(test, "вращение", new Vec3(0, 90, 0), body.spin(), 0.1);
				same(test, "четверть оборота против часовой", new Vec3(-1, 0, 0), ship.turnToWorld(Direction.NORTH), 1e-2);
				test.succeed();
			}
		});
	}

	/** Закреплённый висит, что бы с ним ни делали, а отпущенный падает; половинное тяготение — вдвое слабее. Не числа не принимаются. */
	@GameTest(maxTicks = 80, skyAccess = true)
	public void a_pinned_ship_ignores_forces(GameTestHelper test) {
		fill(test, 3, 5, 3, 4, 5, 3, Blocks.STONE_BRICKS);
		ServerConstruct ship = afloat(test, 3, 5, 3);
		Vec3[] from = {null, null};
		live(test, ship, t -> {
			Body body = ship.body();
			if (t == 1) {
				body.setGravity(0.5);
				body.setPinned(true);
				from[0] = body.center();
			} else if (t < 20) {
				body.applyForce(new Vec3(body.mass() * 100, 0, 0));
				body.applyImpulse(new Vec3(0, body.mass() * 100, 0));
				body.setVelocity(new Vec3(0, 0, 50));
			} else if (t == 20) {
				check(test, ship.pinned(), "не закреплён");
				same(test, "место", from[0], body.center(), 1e-6);
				same(test, "скорость", Vec3.ZERO, body.velocity(), 1e-6);
				body.setPinned(false);
			} else if (t == 23) {
				// первый тик отпущенный мог ждать, пока движок узнает о мире вокруг него
				from[1] = body.velocity();
			} else if (t == 33) {
				// воздух чуть тормозит и медленного
				near(test, "ускорение падения", -FALL / 2 * 10 / 20, body.velocity().y - from[1].y, 5e-3);
				for (Consumer<Vec3> what : List.<Consumer<Vec3>>of(body::applyForce, body::applyImpulse, body::applyTorque, body::setVelocity, body::setSpin)) {
					try {
						what.accept(new Vec3(0, Double.NaN, 0));
						throw test.assertionException(Component.literal("не число принято"));
					} catch (IllegalArgumentException right) {
						// мод узнает об ошибке там, где её сделал
					}
				}
				test.succeed();
			}
		});
	}

	// построить и убрать

	/** Чертёж встаёт туда и так, как просили, со всем содержимым, хоть выше неба. */
	@GameTest(maxTicks = 60, skyAccess = true)
	public void a_blueprint_is_built_where_asked(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		put(test, 1, 1, 1, Blocks.CHEST, new ItemStack(Items.DIAMOND, 5));
		CompoundTag contents = test.getBlockEntity(new BlockPos(1, 1, 1), BaseContainerBlockEntity.class).saveWithoutMetadata(level.registryAccess());
		Blueprint plan = new Blueprint().set(BlockPos.ZERO, Blocks.GOLD_BLOCK.defaultBlockState()).set(new BlockPos(1, 0, 0), Blocks.STONE.defaultBlockState())
				.set(new BlockPos(2, 0, 0), Blocks.CHEST.defaultBlockState(), contents);
		check(test, "0".equals(refusal(() -> Construct.build(level, new Blueprint(), test.absoluteVec(new Vec3(4, 5, 4)))) == null ? "1" : "0"), "построено из ничего");
		Vec3 at = test.absoluteVec(new Vec3(4.25, 5.5, 5.75)), sky = at.add(0, 340, 0);
		ServerConstruct ship = built(test, () -> Construct.build(level, plan, at, new Quaterniond().rotateY(Math.PI / 2)));
		ServerConstruct high = built(test, () -> Construct.build(level, plan, sky));
		heard(test, ship, "BUILT");
		BlockPos gold = find(ship, Blocks.GOLD_BLOCK), chest = find(ship, Blocks.CHEST);
		same(test, "середина", at, ship.toWorld(gold), 1e-4);
		same(test, "четверть оборота против часовой", at.add(0, 0, -2), ship.toWorld(chest), 1e-4);
		same(test, "выше неба", sky, high.toWorld(find(high, Blocks.GOLD_BLOCK)), 1e-4);
		check(test, level.getBlockEntity(chest) instanceof BaseContainerBlockEntity box && box.getItem(0).is(Items.DIAMOND) && box.getItem(0).getCount() == 5, "сундук пуст");
		double[] was = {0, 0};
		live(test, ship, t -> {
			if (t == 3) {
				was[0] = ship.velocity().y;
				was[1] = high.velocity().y;
			} else if (t == 9) {
				near(test, "падает", -FALL * 6 / 20, ship.velocity().y - was[0], 0.01);
				near(test, "и выше неба", -FALL * 6 / 20, high.velocity().y - was[1], 0.01);
				test.succeed();
			}
		});
	}

	/** Чертежом может быть любая постройка самой игры. */
	@GameTest(maxTicks = 60, skyAccess = true)
	public void a_structure_of_the_game_is_a_blueprint(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		check(test, Blueprint.load(level, id("no_such_thing")) == null, "нашлась постройка, которой нет");
		Blueprint igloo = Blueprint.load(level, Identifier.withDefaultNamespace("igloo/top"));
		check(test, igloo != null && igloo.size() > 60, "иглу из %s блоков", igloo == null ? null : igloo.size());
		igloo.forEachBlock((pos, state) -> check(test, !state.is(Blocks.JIGSAW) && !state.is(Blocks.STRUCTURE_BLOCK) && !state.isAir(), "в чертеже %s", state));
		ServerConstruct ship = built(test, () -> Construct.build(level, igloo, test.absoluteVec(new Vec3(4, 30, 4))));
		check(test, size(ship) == igloo.size() && find(ship, Blocks.FURNACE) != null, "построено %d блоков из %d", size(ship), igloo.size());
		live(test, ship, t -> {
			if (t == 3) {
				ship.remove();
				check(test, !ship.exists(), "не убрано");
				test.succeed();
			}
		});
	}

	/** Убранная конструкция блоков не оставляет, а всё, что в ней лежало и на ней висело, — до последней вещи. */
	@GameTest(maxTicks = 60, skyAccess = true)
	public void a_removed_ship_leaves_what_it_carried(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		Shipyard.floor(test);
		fill(test, 1, 3, 3, 6, 3, 3, Blocks.OAK_PLANKS);
		cargo(test);
		ServerConstruct ship = afloat(test, 1, 3, 3);
		live(test, ship, t -> {
			if (t == 5) {
				ship.remove();
				check(test, !ship.exists() && Construct.get(level, ship.uuid()) == null, "корабль ещё здесь");
				heard(test, ship, "ASSEMBLED", "REMOVED");
			} else if (t == 8) {
				kept(test);
				check(test, dropped(test, Items.OAK_PLANKS) + dropped(test, Items.CHEST) + dropped(test, Items.FURNACE) + dropped(test, Items.BEEHIVE) == 0, "выпали и сами блоки");
				test.succeed();
			}
		});
	}

	/** Рассыпанная на вещи отдаёт и блоки, и всё, что на них было. */
	@GameTest(maxTicks = 60, skyAccess = true)
	public void a_crumbled_ship_becomes_things(GameTestHelper test) {
		Shipyard.floor(test);
		fill(test, 1, 3, 3, 6, 3, 3, Blocks.OAK_PLANKS);
		cargo(test);
		ServerConstruct ship = afloat(test, 1, 3, 3);
		live(test, ship, t -> {
			if (t == 5) {
				ship.crumble();
			} else if (t == 7) {
				heard(test, ship, "ASSEMBLED", "BROKEN");
			} else if (t == 50) {
				kept(test);
				check(test, dropped(test, Items.OAK_PLANKS) == 6 && dropped(test, Items.CHEST) == 1 && dropped(test, Items.FURNACE) == 1, "досок %d, сундуков %d, печей %d",
						dropped(test, Items.OAK_PLANKS), dropped(test, Items.CHEST), dropped(test, Items.FURNACE));
				test.succeed();
			}
		});
	}

	/** Груз на палубе из шести досок: сундук, шалкер, печь, улей с пчелой и рамка с часами. */
	private static void cargo(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		put(test, 1, 4, 3, Blocks.CHEST, new ItemStack(Items.DIAMOND, 5));
		put(test, 2, 4, 3, Blocks.SHULKER_BOX, new ItemStack(Items.EMERALD, 3));
		put(test, 3, 4, 3, Blocks.FURNACE, new ItemStack(Items.RAW_GOLD, 2));
		test.setBlock(4, 4, 3, Blocks.BEEHIVE);
		Bee bee = test.spawnWithNoFreeWill(EntityType.BEE, new Vec3(4.5, 5, 3.5));
		test.getBlockEntity(new BlockPos(4, 4, 3), BeehiveBlockEntity.class).addOccupant(bee);
		ItemFrame frame = new ItemFrame(level, test.absolutePos(new BlockPos(6, 4, 3)), Direction.UP);
		frame.setItem(new ItemStack(Items.CLOCK));
		level.addFreshEntity(frame);
	}

	private static void kept(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		check(test, dropped(test, Items.DIAMOND) == 5 && dropped(test, Items.RAW_GOLD) == 2 && dropped(test, Items.ITEM_FRAME) == 1 && dropped(test, Items.CLOCK) == 1, "алмазов %d, золота %d, рамок %d, часов %d",
				dropped(test, Items.DIAMOND), dropped(test, Items.RAW_GOLD), dropped(test, Items.ITEM_FRAME), dropped(test, Items.CLOCK));
		int emeralds = level.getEntitiesOfClass(ItemEntity.class, Shipyard.column(test), one -> one.getItem().is(Items.SHULKER_BOX)).stream()
				.mapToInt(one -> one.getItem().getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).nonEmptyStream().mapToInt(ItemStack::getCount).sum()).sum();
		check(test, emeralds == 3, "в шалкере изумрудов %d", emeralds);
		List<Bee> bees = level.getEntitiesOfClass(Bee.class, Shipyard.column(test));
		check(test, bees.size() == 1, "пчёл %d", bees.size());
		bees.forEach(Bee::discard);
	}

	/** Мотор забирает всё, что на нём держится, а сам остаётся, где стоял, — и в мире, и на корабле. */
	@GameTest(maxTicks = 40, skyAccess = true)
	public void a_motor_takes_what_it_turns(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 1, 2, 3, 5, 2, 3, Blocks.STONE_BRICKS);
		test.setBlock(3, 3, 3, Blocks.LODESTONE);
		fill(test, 1, 4, 3, 5, 4, 3, Blocks.OAK_PLANKS);
		test.setBlock(5, 5, 3, Blocks.OAK_FENCE);
		BlockPos motor = test.absolutePos(new BlockPos(3, 3, 3));
		ServerConstruct rotor = built(test, () -> Construct.launch(level, motor.above(), motor::equals));
		rotor.body().setGravity(0);
		check(test, size(rotor) == 6 && find(rotor, Blocks.LODESTONE) == null, "в мире забрал блоков %d", size(rotor));
		check(test, level.getBlockState(motor).is(Blocks.LODESTONE) && test.getBlockState(new BlockPos(1, 2, 3)).is(Blocks.STONE_BRICKS), "мотор ушёл вместе с ротором");
		fill(test, 1, 4, 5, 5, 4, 5, Blocks.OAK_PLANKS);
		test.setBlock(3, 5, 5, Blocks.LODESTONE);
		fill(test, 2, 6, 5, 4, 6, 5, Blocks.SPRUCE_PLANKS);
		ServerConstruct ship = afloat(test, 3, 4, 5);
		live(test, ship, t -> {
			if (t == 2) {
				BlockPos own = find(ship, Blocks.LODESTONE);
				ServerConstruct part = built(test, () -> Construct.launch(level, own.above(), own::equals));
				check(test, size(part) == 3 && find(part, Blocks.SPRUCE_PLANKS) != null, "на корабле забрал блоков %d", size(part));
				check(test, size(ship) == 6 && find(ship, Blocks.LODESTONE) != null, "от корабля осталось блоков %d", size(ship));
				same(test, "место отделённого", Vec3.atCenterOf(test.absolutePos(new BlockPos(3, 6, 5))), part.toWorld(aboard(test, part, 3, 6, 5)), 0.02);
				check(test, refused("whole", () -> Construct.launch(level, own.below(), pos -> false)), "отделил весь корабль от него самого");
				check(test, refused("already", () -> Construct.launch(level, own.below())), "спустил корабль ещё раз");
				test.succeed();
			}
		});
	}

	/** Отказали ли, и именно поэтому. */
	private static boolean refused(String why, Built how) {
		return Component.translatable("construct.dragonfly.refusal." + why).getString().equals(refusal(how));
	}

	// события

	/** Что записали, ещё когда просили собрать, то на ней есть с рождения: и на целой, и на отделённой. */
	@GameTest(maxTicks = 40, skyAccess = true)
	public void a_ship_is_born_signed(GameTestHelper test) {
		fill(test, 1, 3, 3, 6, 3, 3, Blocks.OAK_PLANKS);
		test.setBlock(6, 4, 3, SIGNED);
		ServerConstruct ship = afloat(test, 1, 3, 3);
		live(test, ship, t -> {
			if (t == 2) {
				check(test, "собрана".equals(ship.get(NAME)) && "собрана".equals(BORN.get(ship.uuid())), "на корабле записано %s, а при рождении %s", ship.get(NAME), BORN.get(ship.uuid()));
				Construct piece = built(test, () -> ship.split(List.of(aboard(test, ship, 5, 3, 3), aboard(test, ship, 6, 3, 3), aboard(test, ship, 6, 4, 3))));
				check(test, "отделена от собрана".equals(piece.get(NAME)) && "отделена от собрана".equals(BORN.get(piece.uuid())), "на куске записано %s, а при рождении %s", piece.get(NAME), BORN.get(piece.uuid()));
				check(test, "собрана".equals(ship.get(NAME)), "на целом теперь %s", ship.get(NAME));
				test.succeed();
			}
		});
	}

	/** По просьбе игрока корабль сядет, только если хозяин не против; а сам мод сажает, не спрашивая. */
	@GameTest(maxTicks = 200, skyAccess = true)
	public void a_stranger_may_not_land_it(GameTestHelper test) {
		Shipyard.floor(test);
		fill(test, 2, 2, 2, 4, 2, 4, Blocks.OAK_PLANKS);
		ServerConstruct ship = afloat(test, 3, 2, 3);
		ServerPlayer player = Shipyard.guest(test, GameType.CREATIVE);
		live(test, ship, t -> {
			if (t == 3) {
				LOCKED.add(ship.uuid());
				check(test, refused("forbidden", () -> {
					ship.land(player);
					return ship;
				}), "чужой посадил");
			} else if (t == 6) {
				check(test, ship.exists() && !ServerConstructs.of(test.getLevel()).landing(ship), "садится без спроса");
				LOCKED.remove(ship.uuid());
				check(test, refusal(() -> {
					ship.land(player);
					return ship;
				}) == null, "хозяин не против, а посадить нельзя");
			} else if (t > 6 && !ship.exists()) {
				heard(test, ship, "ASSEMBLED", "LANDED");
				Shipyard.leave(player);
				test.succeed();
			}
		});
	}

	/** Мод может запретить сборку и раздел и сказать почему; блоки при этом остаются как были. */
	@GameTest(maxTicks = 40, skyAccess = true)
	public void a_mod_may_forbid_a_ship(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 1, 3, 3, 3, 3, 3, Blocks.OAK_PLANKS);
		test.setBlock(3, 3, 3, BANNED);
		check(test, "собирать нельзя".equals(refusal(() -> Construct.launch(level, test.absolutePos(new BlockPos(1, 3, 3))))), "запрет не услышан");
		check(test, test.getBlockState(new BlockPos(1, 3, 3)).is(Blocks.OAK_PLANKS) && test.getBlockState(new BlockPos(3, 3, 3)).is(BANNED), "блоков уже нет");
		test.setBlock(3, 3, 3, Blocks.OAK_PLANKS);
		ServerConstruct ship = afloat(test, 1, 3, 3);
		live(test, ship, t -> {
			if (t == 2) {
				BlockPos end = aboard(test, ship, 3, 3, 3);
				level.setBlockAndUpdate(end, BANNED.defaultBlockState());
				check(test, "делить нельзя".equals(refusal(() -> ship.split(List.of(end)))), "запрет делить не услышан");
				check(test, size(ship) == 3 && Construct.at(level, end) == ship, "блоков осталось %d", size(ship));
				test.succeed();
			}
		});
	}

	/** О каждом тике живой конструкции мод узнаёт ровно один раз. */
	@GameTest(maxTicks = 40, skyAccess = true)
	public void every_tick_is_told_once(GameTestHelper test) {
		test.setBlock(3, 3, 3, Blocks.OAK_PLANKS);
		ServerConstruct ship = afloat(test, 3, 3, 3);
		int[] before = {0};
		live(test, ship, t -> {
			if (t == 5) {
				check(test, ship.ticking() && !ship.asleep(), "не живёт");
				before[0] = TICKS.getOrDefault(ship.uuid(), 0);
			} else if (t == 15) {
				check(test, TICKS.get(ship.uuid()) - before[0] == 10, "за десять тиков — %d", TICKS.get(ship.uuid()) - before[0]);
				test.succeed();
			}
		});
	}

	/** Об ударе мод узнаёт всё: кто, обо что, где, как быстро и с какой силой. Энергия — та, с которой он падал. */
	@GameTest(maxTicks = 100, skyAccess = true)
	public void a_blow_is_told_as_it_was(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		Shipyard.floor(test);
		test.setBlock(3, 1, 3, Blocks.OBSIDIAN);
		test.setBlock(3, 5, 3, Blocks.IRON_BLOCK);
		ServerConstruct ship = built(test, () -> Construct.launch(level, test.absolutePos(new BlockPos(3, 5, 3))));
		live(test, ship, t -> {
			List<ConstructEvents.Hit> knocks = KNOCKS.getOrDefault(ship.uuid(), List.of());
			if (!knocks.isEmpty() && t > 40) {
				ConstructEvents.Hit hit = knocks.getFirst();
				double mass = ship.body().mass(), fast = Math.sqrt(2 * FALL * 3);
				check(test, hit.constructs().equals(List.of(ship)) && hit.level() == level, "ударились %s", hit.constructs());
				check(test, hit.blocks().size() == 2 && hit.blocks().getFirst().equals(find(ship, Blocks.IRON_BLOCK)) && hit.blocks().getLast().equals(test.absolutePos(new BlockPos(3, 1, 3))), "встретились %s", hit.blocks());
				near(test, "скорость", fast, hit.speed(), 0.1 * fast);
				// с ним в тот же тик пришёл и вес, а чуть-чуть железо ещё и отскочило
				near(test, "импульс", mass * (fast + FALL / 20), hit.impulse(), 0.1 * mass * fast);
				near(test, "энергия", mass * FALL * 3, hit.energy(), 0.15 * mass * FALL * 3);
				near(test, "высота удара", test.absolutePos(new BlockPos(3, 2, 3)).getY(), hit.point().y, 0.05);
				check(test, knocks.size() < 6, "ударов %d", knocks.size());
				test.succeed();
			}
		});
	}

	/** Вместо блока, который ломает удар, мод может оставить другой. */
	@GameTest(maxTicks = 100, skyAccess = true)
	public void a_mod_may_leave_another_block(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		Shipyard.floor(test);
		test.setBlock(3, 7, 3, TOUGH);
		ServerConstruct ship = built(test, () -> Construct.launch(level, test.absolutePos(new BlockPos(3, 7, 3))));
		live(test, ship, t -> {
			if (HEARD.get(ship.uuid()).size() > 1 && t > 40) {
				heard(test, ship, "ASSEMBLED", "разбился");
				check(test, ship.exists() && size(ship) == 1 && find(ship, Blocks.COBBLESTONE) != null, "вместо стекла не булыжник");
				test.succeed();
			}
		});
	}

	/** Под защитой блок цел, сняли её — разбился. */
	@GameTest(maxTicks = 200, skyAccess = true)
	public void a_guard_may_be_lifted(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		Shipyard.floor(test);
		test.setBlock(3, 7, 3, GUARDED);
		ServerConstruct ship = built(test, () -> Construct.launch(level, test.absolutePos(new BlockPos(3, 7, 3))));
		live(test, ship, t -> {
			if (t == 50) {
				check(test, KNOCKS.containsKey(ship.uuid()) && ship.exists() && find(ship, GUARDED) != null, "под защитой разбился");
				guard = false;
				Protection.changed(level);
				ship.body().setVelocity(new Vec3(0, 9, 0));
			} else if (t > 52 && !ship.exists()) {
				guard = true;
				Protection.changed(level);
				heard(test, ship, "ASSEMBLED", "BROKEN");
				test.succeed();
			}
		});
	}

	/** Кто помнит чужие места, помнит их и после сборки, раскола и посадки с поворотом. */
	@GameTest(maxTicks = 300, skyAccess = true)
	public void whoever_remembers_places_is_told_where_they_moved(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 1, 3, 3, 6, 3, 3, Blocks.OAK_PLANKS);
		test.setBlock(1, 4, 3, MARK);
		test.setBlock(6, 4, 3, Probe.BLOCK);
		BlockPos mark = test.absolutePos(new BlockPos(1, 4, 3)), far = test.absolutePos(new BlockPos(0, 0, 0));
		Probe.Memory memory = test.getBlockEntity(new BlockPos(6, 4, 3), Probe.Memory.class);
		memory.friend = mark;
		memory.side = Direction.EAST;
		KNOWN.put(test, mark);
		KNOWN.put(mark, far);
		ServerConstruct ship = afloat(test, 1, 3, 3);
		int[] landed = {0};
		live(test, ship, t -> {
			if (t == 1) {
				BlockPos now = find(ship, MARK);
				check(test, now.equals(memory(level, find(ship, Probe.BLOCK)).friend) && now.equals(KNOWN.get(test)), "после сборки помнят %s и %s, а метка в %s", memory(level, find(ship, Probe.BLOCK)).friend, KNOWN.get(test), now);
				check(test, far.equals(KNOWN.get(mark)), "адрес того, кто не ехал, сменился");
				ship.body().setSpin(new Vec3(0, 90, 0));
			} else if (t == 21) {
				ship.body().setSpin(Vec3.ZERO);
				ship.body().setVelocity(Vec3.ZERO);
			} else if (t == 23) {
				try {
					ship.land();
				} catch (AssemblyException refused) {
					throw test.assertionException(refused.reason());
				}
			} else if (t > 23 && !ship.exists()) {
				if (landed[0]++ == 0) {
					heard(test, ship, "ASSEMBLED", "LANDED");
					List<BlockPos> marks = Shipyard.find(test, MARK), probes = Shipyard.find(test, Probe.BLOCK);
					check(test, marks.size() == 1 && probes.size() == 1, "меток %d, пультов %d", marks.size(), probes.size());
					BlockPos now = test.absolutePos(marks.getFirst());
					Probe.Memory there = memory(level, test.absolutePos(probes.getFirst()));
					check(test, now.equals(there.friend) && now.equals(KNOWN.get(test)), "после посадки помнят %s и %s, а метка в %s", there.friend, KNOWN.get(test), now);
					check(test, there.side == Direction.NORTH, "смотрел на восток, повернули на четверть против часовой, а смотрит на %s, и метка от него — %s", there.side, now.subtract(there.getBlockPos()));
					KNOWN.remove(test);
					KNOWN.remove(mark);
					test.succeed();
				}
			}
		});
	}

	private static Probe.Memory memory(ServerLevel level, BlockPos pos) {
		return (Probe.Memory) level.getBlockEntity(pos);
	}

	/** Отвалившийся кусок уносит с собой и то, что помнит, а тот, кто остался, — нет. */
	@GameTest(maxTicks = 60, skyAccess = true)
	public void a_piece_remembers_places_of_the_whole(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 1, 3, 3, 6, 3, 3, Blocks.OAK_PLANKS);
		test.setBlock(1, 4, 3, MARK);
		test.setBlock(6, 4, 3, Probe.BLOCK);
		test.getBlockEntity(new BlockPos(6, 4, 3), Probe.Memory.class).friend = test.absolutePos(new BlockPos(1, 4, 3));
		KNOWN.put(test, test.absolutePos(new BlockPos(6, 4, 3)));
		ServerConstruct ship = afloat(test, 1, 3, 3);
		live(test, ship, t -> {
			if (t == 3) {
				Construct piece = built(test, () -> ship.split(List.of(aboard(test, ship, 5, 3, 3), aboard(test, ship, 6, 3, 3), aboard(test, ship, 6, 4, 3))));
				BlockPos probe = find(piece, Probe.BLOCK), mark = find(ship, MARK);
				check(test, probe != null && mark != null, "пульт в %s, метка в %s", probe, mark);
				check(test, mark.equals(memory(level, probe).friend), "пульт помнит %s, а метка в %s", memory(level, probe).friend, mark);
				check(test, probe.equals(KNOWN.get(test)), "мир помнит %s, а пульт в %s", KNOWN.get(test), probe);
				KNOWN.remove(test);
				test.succeed();
			}
		});
	}
}
