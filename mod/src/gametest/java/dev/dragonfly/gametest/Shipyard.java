package dev.dragonfly.gametest;

import com.mojang.authlib.GameProfile;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.ConstructEvents;
import dev.dragonfly.construct.Assembly;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.engine.EngineWorld;
import dev.dragonfly.entity.Attached;
import dev.dragonfly.gametest.mixin.GameTestHelperAccessor;
import dev.dragonfly.gametest.mixin.ServerGamePacketListenerImplAccessor;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.concurrent.locks.LockSupport;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestListener;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.config.PrepareSpawnTask;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Чем проверки строят и двигают конструкции. */
public final class Shipyard {
	/** Просторная клетка, 24×8×24: в ней конструкция разгоняется, не залетая к соседям. Обычная — 8×8×8. */
	static final String WIDE = "dragonfly-test:wide";
	/** Столько тяготение отнимает у скорости за тик. */
	private static final Vec3 LIFT = new Vec3(0, 9.81 * 0.05 * 0.5, 0);
	/** Конструкции каждой идущей проверки. Кончилась — они исчезают: иначе долетели бы до соседней клетки и задели чужих. */
	private static final Map<GameTestInfo, List<ServerConstruct>> FLEETS = new IdentityHashMap<>();

	/** Что проверить утром тика: конструкции уже встали на места, а существа ещё не ходили. Ответил «да» — больше не спрашивать. */
	static final List<BooleanSupplier> MORNING = new ArrayList<>();

	static {
		ServerTickEvents.START_WORLD_TICK.register(level -> MORNING.removeIf(BooleanSupplier::getAsBoolean));
		ConstructEvents.PARTED.register((whole, piece) -> FLEETS.values().stream().filter(fleet -> fleet.contains(whole)).forEach(fleet -> fleet.add((ServerConstruct) piece)));
	}

	private Shipyard() {
	}

	/** Убирает за проверкой, чем бы она ни кончилась. */
	private record Cleaner() implements GameTestListener {
		@Override
		public void testStructureLoaded(GameTestInfo test) {
		}

		@Override
		public void testPassed(GameTestInfo test, GameTestRunner runner) {
			FLEETS.remove(test).forEach(Shipyard::scrap);
		}

		@Override
		public void testFailed(GameTestInfo test, GameTestRunner runner) {
			testPassed(test, runner);
		}

		@Override
		public void testAddedForRerun(GameTestInfo original, GameTestInfo copy, GameTestRunner runner) {
		}
	}

	/** Клетки двора внутри её коробки и на одну вокруг: там всё, что на ней стоит и висит. Где среди них её ноль, никто не обещал. */
	public static Iterable<BlockPos> cells(Construct construct) {
		AABB box = construct.box().inflate(1).move(construct.zero);
		return BlockPos.betweenClosed(BlockPos.containing(box.getMinPosition()), BlockPos.containing(box.maxX - 0.5, box.maxY - 0.5, box.maxZ - 0.5));
	}

	/** Убирает её вместе со всеми блоками. */
	public static void scrap(ServerConstruct built) {
		ServerLevel level = built.level();
		// с диска она возвращается другим объектом
		ServerConstruct construct = ServerConstructs.of(level).all().stream().filter(one -> one.uuid.equals(built.uuid)).findFirst().orElse(null);
		if (construct == null) {
			return;
		}
		Attached.within(level, construct.box().move(construct.zero).inflate(1)).forEach(Entity::discard);
		for (BlockPos pos : cells(construct)) {
			level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
		}
	}

	/** Всё, что над площадкой проверки, до самого неба. Дальше заглядывать нельзя: в пяти блоках идёт чужая, и какая — каждый раз иначе. */
	static AABB column(GameTestHelper test) {
		return test.getBounds().inflate(2, 0, 2).expandTowards(0, 400, 0);
	}

	static void floor(GameTestHelper test) {
		fill(test, 0, 0, 0, 7, 0, 7, Blocks.STONE);
	}

	static void fill(GameTestHelper test, int x1, int y1, int z1, int x2, int y2, int z2, Block block) {
		for (BlockPos pos : BlockPos.betweenClosed(x1, y1, z1, x2, y2, z2)) {
			test.setBlock(pos, block);
		}
	}

	static ServerConstruct assemble(GameTestHelper test, int x1, int y1, int z1, int x2, int y2, int z2) {
		BlockPos from = test.absolutePos(new BlockPos(x1, y1, z1)), to = test.absolutePos(new BlockPos(x2, y2, z2));
		try {
			return adopt(test, Assembly.assemble(test.getLevel(), Assembly.box(test.getLevel(), from, to)));
		} catch (AssemblyException refused) {
			throw test.assertionException(refused.reason());
		}
	}

	/** Где в клетке теста стоят такие блоки. */
	static List<BlockPos> find(GameTestHelper test, Block block) {
		return find(test, state -> state.is(block));
	}

	static List<BlockPos> find(GameTestHelper test, Predicate<BlockState> which) {
		List<BlockPos> found = new ArrayList<>();
		AABB cell = test.getBounds();
		for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(cell.getMinPosition()), BlockPos.containing(cell.getMaxPosition()))) {
			if (which.test(test.getLevel().getBlockState(pos))) {
				// relativePos самой игры поворачивает место на пол-оборота
				found.add(pos.subtract(test.absolutePos(BlockPos.ZERO)));
			}
		}
		return found;
	}

	/** Спускает всё, что связано с этим блоком. */
	static ServerConstruct launch(GameTestHelper test, int x, int y, int z) {
		try {
			return adopt(test, Assembly.launch(test.getLevel(), test.absolutePos(new BlockPos(x, y, z)), null));
		} catch (AssemblyException refused) {
			throw test.assertionException(refused.reason());
		}
	}

	/** Конструкция принадлежит этой проверке и исчезнет вместе с ней. */
	static ServerConstruct adopt(GameTestHelper test, ServerConstruct construct) {
		FLEETS.computeIfAbsent(((GameTestHelperAccessor) test).dragonfly$info(), info -> {
			info.addListener(new Cleaner());
			return new ArrayList<>();
		}).add(construct);
		return construct;
	}

	/** Задаёт скорости на ближайший шаг: если звать каждый тик, конструкция движется ровно и не падает. */
	static void steer(GameTestHelper test, ServerConstruct construct, Vec3 velocity, Vec3 spin) {
		ServerConstructs.of(test.getLevel()).launch(construct, velocity.add(LIFT), spin);
	}

	/** Убирает стены клетки: палуба, кружась, билась бы о них углами и ломалась. */
	static void open(GameTestHelper test) {
		AABB cell = test.getBounds();
		for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(cell.minX - 1, cell.minY, cell.minZ - 1), BlockPos.containing(cell.maxX, cell.maxY, cell.maxZ))) {
			if (test.getLevel().getBlockState(pos).is(Blocks.BARRIER)) {
				test.getLevel().removeBlock(pos, false);
			}
		}
	}

	/**
	 * Рейс: палуба стоит десять тиков, потом ходит взад и вперёд, кружится и качается.
	 *
	 * @param script что делать на каждом тике; первый — когда она родилась
	 */
	static void voyage(GameTestHelper test, ServerConstruct deck, IntConsumer script) {
		open(test);
		live(test, deck, t -> {
			double phase = (t - 10) * 0.1;
			steer(test, deck, t > 10 ? new Vec3(2 * Math.cos(phase), Math.cos(phase * 2), 0) : Vec3.ZERO,
					t > 10 ? new Vec3(0.3 * Math.cos(phase), 1, 0) : Vec3.ZERO);
			script.accept(t);
		});
	}

	/** Каждый тик с рождения конструкции и до первой неудачи. */
	static void live(GameTestHelper test, ServerConstruct construct, IntConsumer script) {
		play(test, () -> born(construct), script);
	}

	/** Каждый тик до первой неудачи: иначе причину заслонили бы её последствия. */
	static void play(GameTestHelper test, IntConsumer script) {
		play(test, () -> true, script);
	}

	private static void play(GameTestHelper test, BooleanSupplier ready, IntConsumer script) {
		int[] tick = {0};
		test.onEachTick(() -> {
			if (tick[0] >= 0 && ready.getAsBoolean()) {
				int t = ++tick[0];
				tick[0] = -1;
				script.accept(t);
				tick[0] = t;
			}
		});
	}

	static void check(GameTestHelper test, boolean good, String what, Object... parts) {
		test.assertTrue(good, Component.literal(what.formatted(parts)));
	}

	static void near(GameTestHelper test, String what, double expected, double actual, double error) {
		check(test, Math.abs(expected - actual) <= error, "%s: ждали %.4f, вышло %.4f", what, expected, actual);
	}

	static boolean born(ServerConstruct construct) {
		return construct.box().getYsize() > 0;
	}

	/** Блок мира (от угла теста) → тот же блок во дворе, пока конструкция не сдвинулась. */
	static BlockPos inYard(GameTestHelper test, ServerConstruct construct, int x, int y, int z) {
		return BlockPos.containing(construct.toYard(Vec3.atCenterOf(test.absolutePos(new BlockPos(x, y, z)))));
	}

	/** Единственный блок на ней. */
	static BlockPos only(dev.dragonfly.api.Construct construct) {
		BlockPos[] found = {null};
		construct.forEachBlock((pos, state) -> found[0] = pos.immutable());
		return found[0];
	}

	/** Так бывает, когда снимок старого движка новому не подошёл: мир в нём пуст, и всё ему рассказывают заново. */
	static void anew(ServerLevel level) {
		EngineWorld world = ServerConstructs.of(level).engine();
		try {
			Object engine = field("engine").get(world);
			Method open = EngineWorld.class.getDeclaredMethod("open", engine.getClass());
			open.setAccessible(true);
			field("id").set(world, open.invoke(world, engine));
			((Runnable) field("rebuild").get(world)).run();
		} catch (ReflectiveOperationException broken) {
			throw new IllegalStateException(broken);
		}
	}

	private static Field field(String name) throws NoSuchFieldException {
		Field field = EngineWorld.class.getDeclaredField(name);
		field.setAccessible(true);
		return field;
	}

	/** Настоящий игрок на сервере, только без клиента. Пакеты за него шлёт проверка. */
	static ServerPlayer guest(GameTestHelper test, GameType mode) {
		MinecraftServer server = test.getLevel().getServer();
		CommonListenerCookie cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "guest"), false);
		ServerPlayer player = new ServerPlayer(server, test.getLevel(), cookie.gameProfile(), cookie.clientInformation());
		Connection connection = new Connection(PacketFlow.SERVERBOUND);
		new EmbeddedChannel(connection);
		server.getPlayerList().placeNewPlayer(connection, player, cookie);
		player.setGameMode(mode);
		player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		return player;
	}

	/** Ставит игрока в точку мира и подтверждает это за его клиент. */
	static void put(ServerPlayer player, Vec3 at) {
		player.connection.teleport(at.x, at.y, at.z, player.getYRot(), player.getXRot());
		accept(player);
	}

	static void accept(ServerPlayer player) {
		player.connection.handleAcceptTeleportPacket(new ServerboundAcceptTeleportationPacket(((ServerGamePacketListenerImplAccessor) player.connection).dragonfly$teleports()));
	}

	/** Игрок возвращается в игру: место ему готовит сам сервер. Спрашивать каждый тик, пока не ответит, что готово, — и впускать. */
	static PrepareSpawnTask knock(GameTestHelper test, GameProfile profile) {
		PrepareSpawnTask task = new PrepareSpawnTask(test.getLevel().getServer(), new NameAndId(profile));
		task.start(packet -> {
		});
		return task;
	}

	/**
	 * Готово ли место для входящего. Чанки ему грузят другие потоки, а тики в проверках идут без передышки: пока не готово, им уступают время, иначе
	 * девятьсот тиков проходят раньше одной загрузки.
	 */
	static boolean answered(PrepareSpawnTask task) {
		if (task.tick()) {
			return true;
		}
		LockSupport.parkNanos(5_000_000);
		return false;
	}

	static ServerPlayer enter(PrepareSpawnTask task, GameProfile profile) {
		Connection connection = new Connection(PacketFlow.SERVERBOUND);
		new EmbeddedChannel(connection);
		ServerPlayer player = task.spawnPlayer(connection, CommonListenerCookie.createInitial(profile, false));
		player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		accept(player);
		return player;
	}

	static void leave(ServerPlayer player) {
		player.level().getServer().getPlayerList().remove(player);
	}

	/** На что игрок смотрит, если повернётся к этой точке мира. */
	static BlockHitResult look(ServerPlayer player, Vec3 at) {
		player.lookAt(EntityAnchorArgument.Anchor.EYES, at);
		return (BlockHitResult) player.pick(player.blockInteractionRange(), 1, false);
	}
}
