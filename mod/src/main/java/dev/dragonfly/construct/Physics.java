package dev.dragonfly.construct;

import dev.dragonfly.Rules;
import dev.dragonfly.block.BlockBook;
import dev.dragonfly.engine.EngineWorld;
import dev.dragonfly.engine.protocol.Bend;
import dev.dragonfly.engine.protocol.Cracked;
import dev.dragonfly.engine.protocol.Filled;
import dev.dragonfly.engine.protocol.Head;
import dev.dragonfly.engine.protocol.Loose;
import dev.dragonfly.engine.protocol.Moved;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.engine.protocol.Pressed;
import dev.dragonfly.engine.protocol.Settings;
import dev.dragonfly.engine.protocol.Smashed;
import dev.dragonfly.engine.protocol.Snapped;
import dev.dragonfly.engine.protocol.Struck;
import dev.dragonfly.engine.protocol.Strung;
import dev.dragonfly.engine.protocol.Torn;
import dev.dragonfly.terrain.Terrain;
import java.nio.ByteBuffer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.border.WorldBorder;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Физика одного измерения: мир движка, рельеф для него и разговор с ним раз в тик. */
public final class Physics implements AutoCloseable {
	private static final Logger LOG = LoggerFactory.getLogger("dragonfly/physics");
	/** Игровых секунд в тике. От {@code /tick rate} не зависит: замедлилась игра — замедлилась и физика. */
	private static final float TICK = 0.05f;
	private static final float GRAVITY = 9.81f;
	/** Воздух у поверхности, кг в блоке, и какую его долю теряет каждый блок высоты. */
	private static final float AIR = 1.225f, THINNING = 0.00012f;
	/** Последний край мира: по сторонам — там же, где и у игры, а вверх и вниз — откуда она возвращает игроков. */
	private static final int EDGE = (int) WorldBorder.MAX_CENTER_COORDINATE, HIGHEST = Level.MAX_ENTITY_SPAWN_Y;

	/**
	 * Шагу есть время до следующего тика: игра в это время всё равно его ждёт. Без часов предел считается в операциях, и каждый запуск
	 * одинаков: {@code -Ddragonfly.clock=false}.
	 */
	private static final boolean CLOCK = !"false".equals(System.getProperty("dragonfly.clock"));
	/** Столько наносекунд уходит на то, чтобы дожить последний подшаг и сложить отчёт. */
	private static final long TAIL = 2_000_000;
	/** Даже когда сама игра не успевает, у шага есть такая доля тика. */
	private static final double LEAST = 0.2;
	/**
	 * Запнулся сервер — и отстал от расписания, а нагоняет он на сэкономленном в каждом тике. Возвращать долг за счёт шага можно понемногу:
	 * такую его часть за тик, но не больше такой доли тика. Иначе одна запинка замедлила бы крушение в несколько раз.
	 */
	private static final double REPAY = 0.05, STRAIN = 0.2;

	/** Сколько потоков считают в каждом измерении; 0 — решает движок. */
	private static volatile int threads;

	private final ServerLevel level;
	private final ServerConstructs constructs;
	private final EngineWorld world;
	private BlockBook book;
	private Terrain terrain;
	/** Граница мира, какой её знает движок. */
	private @Nullable Walls walls;

	/** Где стоят стены; {@link Integer#MIN_VALUE} и {@link Integer#MAX_VALUE} — их нет. */
	private record Walls(int lowX, int lowZ, int highX, int highZ) {
		/** Стоят они по целым блокам, как и для существ, см. {@link WorldBorder#getCollisionShape}. */
		static Walls of(WorldBorder border) {
			return new Walls(low(border.getMinX()), low(border.getMinZ()), high(border.getMaxX()), high(border.getMaxZ()));
		}

		private static int low(double at) {
			return at <= -EDGE ? Integer.MIN_VALUE : Mth.floor(at);
		}

		private static int high(double at) {
			return at >= EDGE ? Integer.MAX_VALUE : Mth.ceil(at);
		}
	}

	private final Head head = new Head();
	private final Moved moved = new Moved();
	private final Filled filled = new Filled();
	private final Struck struck = new Struck();
	private final Smashed smashed = new Smashed();
	private final Cracked cracked = new Cracked();
	private final Loose loose = new Loose();
	private final Snapped snapped = new Snapped();
	private final Pressed pressed = new Pressed();
	private final Strung strung = new Strung();
	private final Bend bend = new Bend();
	private final Torn torn = new Torn();

	Physics(ServerLevel level, ServerConstructs constructs) {
		this.level = level;
		this.constructs = constructs;
		Settings settings = new Settings();
		settings.gravity = GRAVITY;
		settings.bottom = level.getMinSectionY();
		settings.top = level.getMaxSectionY() + 1;
		settings.laws = FabricLoader.getInstance().isDevelopmentEnvironment();
		settings.breaks = level.getGameRules().get(Rules.BREAK_BLOCKS);
		settings.threads = threads;
		world = new EngineWorld(settings, this::introduce);
		introduce();
	}

	/** Рассказывает пустому миру движка об измерении. */
	private void introduce() {
		Orders orders = world.orders();
		orders.air(AIR, 1, level.getSeaLevel(), THINNING, 0, 0, 0);
		orders.border(1, -EDGE, -HIGHEST, -EDGE, EDGE, HIGHEST, EDGE);
		walls = null;
		book = new BlockBook(level, orders);
		terrain = new Terrain(level, orders, book);
		constructs.all().forEach(ServerConstruct::disembody);
		constructs.flesh().forget();
	}

	EngineWorld world() {
		return world;
	}

	Orders orders() {
		return world.orders();
	}

	BlockBook book() {
		return book;
	}

	Terrain terrain() {
		return terrain;
	}

	/** Итоги последнего шага. */
	public Head head() {
		return head;
	}

	/** Забирает посчитанный шаг: новые позы, удары, просьбы движка. */
	boolean settle() {
		ByteBuffer report = world.finish();
		if (report == null) {
			return false;
		}
		head.read(report);
		for (int i = report.getInt(); i > 0; i--) {
			moved.read(report);
			constructs.moved(moved);
		}
		for (int i = report.getInt(); i > 0; i--) {
			filled.read(report);
			constructs.filled(filled);
		}
		for (int i = report.getInt(); i > 0; i--) {
			struck.read(report);
			constructs.impacts().struck(struck);
		}
		for (int i = report.getInt(); i > 0; i--) {
			smashed.read(report);
			constructs.impacts().smashed(smashed);
		}
		for (int i = report.getInt(); i > 0; i--) {
			cracked.read(report);
			constructs.impacts().cracked(cracked);
		}
		for (int i = report.getInt(); i > 0; i--) {
			loose.read(report);
			constructs.parting().loose(loose, report);
		}
		for (int i = report.getInt(); i > 0; i--) {
			snapped.read(report);
		}
		for (int i = report.getInt(); i > 0; i--) {
			pressed.read(report);
			constructs.flesh().pressed(pressed);
		}
		for (int i = report.getInt(); i > 0; i--) {
			strung.read(report);
			for (int j = strung.bends; j > 0; j--) {
				bend.read(report);
			}
		}
		for (int i = report.getInt(); i > 0; i--) {
			torn.read(report);
		}
		for (int i = report.getInt(); i > 0; i--) {
			terrain.want(report.getInt(), report.getInt(), report.getInt());
		}
		for (int i = report.getInt(); i > 0; i--) {
			terrain.forgotten(report.getInt(), report.getInt(), report.getInt());
		}
		for (String text : EngineWorld.texts(report)) {
			LOG.warn("{}: {}", level.dimension().identifier(), text);
		}
		constructs.refit(world);
		return true;
	}

	/** Отдаёт накопленное за тик и начинает шаг; считается он в фоне. */
	void start() {
		terrain.tell();
		Walls now = Walls.of(level.getWorldBorder());
		if (!now.equals(walls)) {
			// её двигают командой, и ползти она может часами
			walls = now;
			world.orders().border(0, now.lowX, Integer.MIN_VALUE, now.lowZ, now.highX, Integer.MAX_VALUE, now.highZ);
		}
		world.start(TICK, span(System.nanoTime() - constructs.began()));
	}

	/**
	 * Сколько настоящих секунд есть у шага; 0 — часы не в счёт.
	 *
	 * @param spent сколько наносекунд этого тика уже ушло
	 */
	private float span(long spent) {
		MinecraftServer server = level.getServer();
		if (!CLOCK || server.tickRateManager().isSprinting() || server instanceof GameTestServer) {
			return 0;
		}
		long tick = server.tickRateManager().nanosecondsPerTick();
		long late = Math.max(0, Util.getNanos() - spent - (server.getNextTickTime() - tick));
		long left = tick - spent - TAIL - (long) Math.min(late * REPAY, tick * STRAIN);
		return (float) (Math.clamp(left, (long) (tick * LEAST), tick) / 1e9);
	}

	/** Во сколько потоков считать дальше, до конца игры; 0 — пусть решает движок. Числа от этого не меняются, только скорость. */
	public static void threads(MinecraftServer server, int count) {
		threads = count;
		for (ServerLevel level : server.getAllLevels()) {
			Physics physics = ServerConstructs.of(level).physics();
			if (physics != null) {
				physics.world.threads(count);
			}
		}
	}

	void unloaded(ChunkPos chunk) {
		terrain.unloaded(chunk);
	}

	@Override
	public void close() {
		world.close();
	}
}
