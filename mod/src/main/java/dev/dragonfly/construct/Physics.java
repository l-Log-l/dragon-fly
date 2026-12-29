package dev.dragonfly.construct;

import dev.dragonfly.Tuning;
import dev.dragonfly.block.BlockBook;
import dev.dragonfly.engine.EngineWorld;
import dev.dragonfly.engine.Report;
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
import dev.dragonfly.engine.protocol.Worked;
import dev.dragonfly.terrain.Dimensions;
import dev.dragonfly.terrain.Terrain;
import java.nio.ByteBuffer;
import java.util.List;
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
public final class Physics implements AutoCloseable, Report.Listener {
	private static final Logger LOG = LoggerFactory.getLogger("dragonfly/physics");
	/** Игровых секунд в тике. От {@code /tick rate} не зависит: замедлилась игра — замедлилась и физика. */
	public static final float TICK = 0.05f;
	/** Настоящее тяготение, блоков/с². */
	private static final double GRAVITY = 9.81;
	/** Воздух у поверхности, кг в блоке, и какую его долю теряет каждый блок высоты. */
	public static final float AIR = Dimensions.AIR, THINNING = Dimensions.THINNING;
	/** Какой воздух уже назван движку. */
	private Dimensions.@Nullable Climate air;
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

	private final Report report = new Report();

	Physics(ServerLevel level, ServerConstructs constructs) {
		this.level = level;
		this.constructs = constructs;
		Settings settings = new Settings();
		settings.gravity = gravity(level);
		settings.bottom = level.getMinSectionY();
		settings.top = level.getMaxSectionY() + 1;
		settings.laws = FabricLoader.getInstance().isDevelopmentEnvironment();
		settings.breaks = Tuning.BREAK_BLOCKS.get();
		settings.threads = Tuning.THREADS.get();
		world = new EngineWorld(settings, this::introduce);
		introduce();
	}

	/** Рассказывает пустому миру движка об измерении. */
	private void introduce() {
		Orders orders = world.orders();
		air = null;
		breathe(orders);
		orders.border(1, -EDGE, -HIGHEST, -EDGE, EDGE, HIGHEST, EDGE);
		walls = null;
		book = new BlockBook(level, orders);
		terrain = new Terrain(level, orders, book);
		constructs.all().forEach(ServerConstruct::disembody);
		constructs.links().lost();
		constructs.flesh().forget();
	}

	/** Воздух измерения; датапак мог назвать его иначе и посреди игры. */
	private void breathe(Orders orders) {
		Dimensions.Climate now = Dimensions.of(level);
		if (air == null || air.air() != now.air() || air.thinning() != now.thinning() || !air.wind().equals(now.wind())) {
			air = now;
			orders.air((float) (AIR * now.air()), 1, level.getSeaLevel(), (float) now.thinning(), (float) now.wind().x, (float) now.wind().y, (float) now.wind().z);
		}
	}

	/** Плотность воздуха на этой высоте, в долях плотности у моря Верхнего мира. Та же формула, что у движка. */
	public static double air(Level level, double y) {
		Dimensions.Climate climate = Dimensions.of(level);
		double part = 1 - Math.clamp((y - level.getSeaLevel()) * climate.thinning(), -16, 32) / 32;
		return climate.air() * Math.pow(part, 32);
	}

	/** Тяготение для конструкций этого измерения, блоков/с². Существ оно не касается: их водит игра. */
	public static float gravity(Level level) {
		return (float) (gravity(Tuning.GRAVITY.get()) * Dimensions.of(level).gravity());
	}

	/** Столько сотых от настоящего. */
	public static float gravity(int part) {
		return (float) (GRAVITY * part / 100);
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
		return report.head;
	}

	/** Забирает посчитанный шаг: новые позы, удары, просьбы движка. */
	boolean settle() {
		ByteBuffer told = world.finish();
		if (told == null) {
			return false;
		}
		report.read(told, this);
		constructs.refit(world);
		return true;
	}

	@Override
	public void moved(Moved now) {
		constructs.moved(now);
	}

	@Override
	public void filled(Filled now) {
		constructs.filled(now);
	}

	@Override
	public void struck(Struck now) {
		constructs.impacts().struck(now);
	}

	@Override
	public void smashed(Smashed now) {
		constructs.impacts().smashed(now);
	}

	@Override
	public void cracked(Cracked now) {
		constructs.impacts().cracked(now);
	}

	@Override
	public Report.@Nullable Cells loose(Loose now) {
		return constructs.parting().loose(now);
	}

	@Override
	public void snapped(Snapped now) {
		constructs.links().snapped(now.joint);
	}

	@Override
	public void pressed(Pressed now) {
		constructs.flesh().pressed(now);
	}

	@Override
	public void strung(Strung now, List<Bend> bends) {
		constructs.links().strung(now, bends);
	}

	@Override
	public void torn(Torn now) {
		constructs.links().torn(now.cord);
	}

	@Override
	public void worked(Worked now) {
		constructs.worked(now);
	}

	@Override
	public void wanted(int x, int y, int z) {
		terrain.want(x, y, z);
	}

	@Override
	public void forgotten(int x, int y, int z) {
		terrain.forgotten(x, y, z);
	}

	@Override
	public void trouble(String text) {
		LOG.warn("{}: {}", level.dimension().identifier(), text);
	}

	/** Отдаёт накопленное за тик и начинает шаг; считается он в фоне. */
	void start() {
		breathe(world.orders());
		world.tune(gravity(level), Tuning.BREAK_BLOCKS.get(), Tuning.THREADS.get());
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
		long tick = server.tickRateManager().nanosecondsPerTick(), most = tick * Tuning.TICK_SHARE.get() / 100;
		long late = Math.max(0, Util.getNanos() - spent - (server.getNextTickTime() - tick));
		long left = most - spent - TAIL - (long) Math.min(late * REPAY, tick * STRAIN);
		return (float) (Math.clamp(left, (long) (tick * LEAST), most) / 1e9);
	}

	void unloaded(ChunkPos chunk) {
		terrain.unloaded(chunk);
	}

	@Override
	public void close() {
		world.close();
	}
}
