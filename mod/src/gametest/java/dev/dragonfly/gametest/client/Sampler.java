package dev.dragonfly.gametest.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Кто чем занят: раз в несколько миллисекунд снимает стеки главных потоков, а в конце говорит, где прошло время. */
final class Sampler implements AutoCloseable {
	private static final int EVERY = 4;
	/** Молчат дольше этого — печатает стеки, не дожидаясь конца. */
	private static final long STUCK = 5_000;

	private final Map<String, Map<String, Integer>> seen = new HashMap<>();
	private final Map<String, Integer> all = new HashMap<>();
	private final Thread watcher = new Thread(this::watch, "sampler");
	/** То же за один тик: чем занят был сервер, когда игра запнулась. */
	private final Map<String, Integer> now = new HashMap<>();
	private volatile String part = "";
	private volatile long alive = System.currentTimeMillis();
	private volatile boolean done;

	Sampler() {
		watcher.setDaemon(true);
		watcher.start();
	}

	/** Началась следующая часть: у каждой свой счёт. */
	void part(String name) {
		part = name;
		alive();
	}

	void alive() {
		alive = System.currentTimeMillis();
	}

	/** Прошёл тик. Если он был долгим, говорит, на что ушёл. */
	void tick(boolean slow) {
		alive();
		synchronized (seen) {
			if (slow) {
				int whole = now.getOrDefault("Thread.run", 1);
				System.out.printf(Locale.ROOT, "ЗАПНУЛСЯ: %d снимков%n", whole);
				now.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).filter(e -> e.getValue() * 20 > whole).limit(60)
						.forEach(e -> System.out.printf(Locale.ROOT, "  %5.1f%% %s%n", 100.0 * e.getValue() / whole, e.getKey()));
			}
			now.clear();
		}
	}

	private static List<Thread> threads() {
		List<Thread> found = new ArrayList<>();
		for (Thread thread : Thread.getAllStackTraces().keySet()) {
			if (thread.getName().equals("Server thread") || thread.getName().equals("Render thread")) {
				found.add(thread);
			}
		}
		return found;
	}

	private void watch() {
		List<Thread> threads = threads();
		long told = 0;
		while (!done) {
			for (Thread thread : threads) {
				take(thread);
			}
			long now = System.currentTimeMillis();
			if (now - alive > STUCK && now - told > STUCK) {
				told = now;
				threads.forEach(thread -> print("ЗАСТРЯЛО " + thread.getName(), thread.getStackTrace(), 45));
			}
			try {
				Thread.sleep(EVERY);
			} catch (InterruptedException stop) {
				return;
			}
		}
	}

	private static void print(String title, StackTraceElement[] stack, int most) {
		StringBuilder text = new StringBuilder(title);
		for (int i = 0; i < Math.min(stack.length, most); i++) {
			text.append("\n    ").append(name(stack[i])).append(':').append(stack[i].getLineNumber());
		}
		System.out.println(text);
	}

	private static String name(StackTraceElement frame) {
		String type = frame.getClassName();
		return type.substring(type.lastIndexOf('.') + 1) + "." + frame.getMethodName();
	}

	private void take(Thread thread) {
		StackTraceElement[] stack = thread.getStackTrace();
		if (stack.length == 0) {
			return;
		}
		String key = part + " | " + thread.getName();
		Set<String> once = new HashSet<>();
		for (StackTraceElement frame : stack) {
			once.add(name(frame));
		}
		synchronized (seen) {
			all.merge(key, 1, Integer::sum);
			Map<String, Integer> counts = seen.computeIfAbsent(key, k -> new HashMap<>());
			once.forEach(name -> counts.merge(name, 1, Integer::sum));
			counts.merge("САМ " + name(stack[0]), 1, Integer::sum);
			if (thread.getName().equals("Server thread")) {
				once.forEach(name -> now.merge(name, 1, Integer::sum));
				now.merge("САМ " + name(stack[0]), 1, Integer::sum);
			}
		}
	}

	@Override
	public void close() {
		done = true;
		synchronized (seen) {
			seen.keySet().stream().sorted().forEach(key -> {
				int whole = all.get(key);
				System.out.printf(Locale.ROOT, "ВРЕМЯ %s: %d снимков%n", key, whole);
				seen.get(key).entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).filter(e -> e.getValue() * 50 > whole).limit(90)
						.forEach(e -> System.out.printf(Locale.ROOT, "  %5.1f%% %s%n", 100.0 * e.getValue() / whole, e.getKey()));
			});
		}
	}
}
