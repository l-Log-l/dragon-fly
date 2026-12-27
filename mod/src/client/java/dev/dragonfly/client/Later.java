package dev.dragonfly.client;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** То, что считать долго: считается в фоне, а пока новое не готово, годится прежнее. */
public final class Later<T> {
	private static final Logger LOG = LoggerFactory.getLogger("dragonfly/later");
	/** Сколько отдыхать после счёта: во столько раз дольше его самого. Мигающая лампа большого корабля не займёт собой поток. */
	private static final int REST = 4;
	private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
	/** Столько счётов идёт разом, остальные ждут: потоки нужны и сеткам, а без сетки не видно ничего. */
	private static final int MOST = Math.max(Runtime.getRuntime().availableProcessors() / 4, 1);
	private static final Queue<Runnable> QUEUE = new ConcurrentLinkedQueue<>();
	private static final AtomicInteger RUNNING = new AtomicInteger();

	/** @param took время самого процессора: пока поток ждал своей очереди, он никого собой не занимал */
	private record Done<T>(T what, long took) {
	}

	private final String name;
	private @Nullable T ready;
	private @Nullable CompletableFuture<Done<T>> next;
	private boolean stale = true, urgent, known;
	private long rested = System.nanoTime();

	public Later(String name) {
		this.name = name;
	}

	/** Прежнее устарело, но ещё сойдёт. */
	public void changed() {
		stale = true;
	}

	/** Прежнее неверно: новое нужно без отдыха. */
	public void wrong() {
		stale = urgent = true;
	}

	/** Последнее готовое; {@code null} — ещё не сосчитано или считать нечего. */
	public @Nullable T get() {
		return ready;
	}

	/** Не устарело ли оно. */
	public boolean fresh() {
		return !stale && next == null;
	}

	/** Считали ли это хоть раз — даже если считать оказалось нечего. */
	public boolean known() {
		return known;
	}

	/**
	 * Раз в кадр: забирает досчитанное и заказывает новое, если оно устарело.
	 *
	 * @param work копирует всё, что может смениться, и отдаёт сам счёт; {@code null} — считать нечего
	 */
	public void refresh(Supplier<@Nullable Supplier<T>> work) {
		if (next != null && next.isDone()) {
			try {
				Done<T> done = next.join();
				ready = done.what;
				rested = System.nanoTime() + done.took * REST;
			} catch (RuntimeException problem) {
				LOG.error("{}: не сосчитано", name, problem);
			}
			next = null;
			known = true;
		}
		if (!stale || next != null || !urgent && System.nanoTime() - rested < 0) {
			return;
		}
		stale = urgent = false;
		Supplier<T> count = work.get();
		if (count == null) {
			ready = null;
			known = true;
			return;
		}
		next = CompletableFuture.supplyAsync(() -> {
			long start = worked();
			return new Done<>(count.get(), worked() - start);
		}, Later::queue);
	}

	private static void queue(Runnable task) {
		QUEUE.add(task);
		call();
	}

	/** Зовёт ещё одного рабочего, если место есть. */
	private static void call() {
		if (RUNNING.getAndUpdate(now -> Math.min(now + 1, MOST)) < MOST) {
			Util.backgroundExecutor().execute(Later::work);
		}
	}

	/** Делает одно дело и снова встаёт в общую очередь игры: в ней ждут и чужие. */
	private static void work() {
		Runnable task = QUEUE.poll();
		if (task != null) {
			task.run();
			Util.backgroundExecutor().execute(Later::work);
		} else if (RUNNING.decrementAndGet() == 0 && !QUEUE.isEmpty()) {
			// новое дело положили как раз тогда, когда уходил последний рабочий
			call();
		}
	}

	private static long worked() {
		return THREADS.isCurrentThreadCpuTimeSupported() ? THREADS.getCurrentThreadCpuTime() : System.nanoTime();
	}
}
