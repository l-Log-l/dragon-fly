package dev.dragonfly.bench;

import com.sun.management.OperatingSystemMXBean;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Ставит сцены одну за другой и пишет, во что каждая обошлась.
 *
 * <p>Тик меряется целиком: от конца ожидания до начала следующего. Так в него входит всё, где бы мод ни работал, и ожидание чужих потоков тоже.
 * Отдельно — время процессора у потока сервера и у всей программы: по нему видно работу, которую мод уносит в другие потоки.
 */
public final class Bench implements ModInitializer {
	public static final Logger LOG = LoggerFactory.getLogger("bench");
	/** За сколько тиков до сборки поставить блоки: свет и чанки успевают успокоиться. */
	private static final int REST = 40, BUILT = 30;

	/** Чем закончить: сервер останавливается, игру с окном закрывает её клиентская часть. */
	public static Consumer<MinecraftServer> finish = server -> server.halt(false);
	/** Сколько игроков дождаться. */
	public static int players;
	/** Какую сцену сейчас показывают: по ней включается съёмка. */
	public static volatile String showing;

	private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
	private static final OperatingSystemMXBean SYSTEM = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();

	private static final Rival RIVAL = new Mod();
	private static final Deque<Stage> LEFT = new ArrayDeque<>();
	private static Arena arena;
	private static Stage now;
	private static int clock, opened;
	private static long woke, spent, burnt;
	private static StringBuilder ticks;
	private static DataOutputStream states;

	@Override
	public void onInitialize() {
		Arrays.stream(System.getProperty("bench.scenes", "").split(",")).filter(name -> !name.isBlank()).map(Stage::parse).forEach(LEFT::add);
		if (LEFT.isEmpty()) {
			return;
		}
		ServerTickEvents.START_SERVER_TICK.register(Bench::tick);
	}

	public static Path out() {
		return Path.of(System.getProperty("bench.out", "bench"));
	}

	private static void tick(MinecraftServer server) {
		if (server.getPlayerList().getPlayerCount() < players) {
			return;
		}
		if (arena == null) {
			open(server);
			return;
		}
		// чанки догружаются, код прогревается
		if (++opened < 100) {
			return;
		}
		if (now == null) {
			now = LEFT.poll();
			clock = -REST;
			if (now == null) {
				close(server);
				return;
			}
			arena.clear();
			if (players > 0) {
				Rival.run(server, "tp @a " + now.view());
				Rival.run(server, "tick rate " + now.rate());
			}
		} else if (clock == -BUILT) {
			now.build().accept(arena);
			// чужой мусор не должен достаться этой сцене
			System.gc();
		} else if (clock == -BUILT / 2) {
			showing = now.name();
		} else if (clock == 0) {
			int left = arena.assemble();
			if (left > 0) {
				LOG.error("{}: не собрано {}", now.name(), left);
			}
		}
	}

	private static void open(MinecraftServer server) {
		for (String command : List.of("forceload add -64 -64 64 64", "time set 6000", "weather clear", "gamemode spectator @a", "gamerule doDaylightCycle false",
				"gamerule doWeatherCycle false", "gamerule doMobSpawning false", "gamerule randomTickSpeed 0", "gamerule minecraft:advance_time false",
				"gamerule minecraft:advance_weather false", "gamerule minecraft:spawn_mobs false", "gamerule minecraft:random_tick_speed 0",
				// Sable от удара блоков не ломает: и здесь пусть будет так же
				"gamerule dragonfly:impacts_break_blocks " + Boolean.getBoolean("bench.breaks"))) {
			Rival.run(server, command);
		}
		arena = new Arena(server.overworld(), RIVAL);
		ticks = new StringBuilder("stage,tick,at_ns,busy_ns,thread_ns,process_ns,aside_us,slowed,bodies\n");
		try {
			Files.createDirectories(out());
			states = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(out().resolve("states.bin")), 1 << 20));
		} catch (IOException refused) {
			throw new UncheckedIOException(refused);
		}
	}

	private static void close(MinecraftServer server) {
		opened = Integer.MIN_VALUE;
		try {
			states.close();
			Files.writeString(out().resolve("ticks.csv"), ticks);
		} catch (IOException refused) {
			throw new UncheckedIOException(refused);
		}
		LOG.info("замер закончен");
		finish.accept(server);
	}

	/** Поток сервера закончил тик и собрался ждать следующего. */
	public static void rests(MinecraftServer server) {
		if (now == null) {
			return;
		}
		long at = System.nanoTime(), busy = at - woke, thread = THREADS.getCurrentThreadCpuTime(), process = SYSTEM.getProcessCpuTime();
		if (clock >= 0) {
			List<Rival.Body> bodies = RIVAL.bodies(arena.level);
			ticks.append(now.name()).append(',').append(clock).append(',').append(at).append(',').append(busy).append(',').append(thread - spent).append(',').append(process - burnt)
					.append(',').append(RIVAL.aside(arena.level)).append(',').append(RIVAL.slowed(arena.level)).append(',').append(bodies.size()).append('\n');
			try {
				write(bodies);
			} catch (IOException refused) {
				throw new UncheckedIOException(refused);
			}
		}
		if (++clock > now.ticks()) {
			LOG.info("{}: готово", now.name());
			showing = null;
			now = null;
		}
		// своя запись в счёт не идёт
		spent = THREADS.getCurrentThreadCpuTime();
		burnt = SYSTEM.getProcessCpuTime();
	}

	private static void write(List<Rival.Body> bodies) throws IOException {
		states.writeInt(clock);
		states.writeInt(bodies.size());
		for (Rival.Body body : bodies) {
			states.writeInt(arena.number(body.handle()));
			for (double value : new double[] {body.center().x, body.center().y, body.center().z, body.velocity().length(), body.bottom(), body.top()}) {
				states.writeFloat((float) value);
			}
		}
	}

	public static void wakes() {
		woke = System.nanoTime();
	}
}
