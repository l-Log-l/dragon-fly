package dev.dragonfly.create;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

/** Дела на потом: механизмы Create узнают, что вокруг, только на своём первом тике. */
final class Later {
	private static final List<Task> TASKS = new ArrayList<>();

	private static final class Task {
		private final Runnable work;
		private int wait;

		private Task(int wait, Runnable work) {
			this.wait = wait;
			this.work = work;
		}
	}

	private Later() {
	}

	static void register() {
		ServerTickEvents.END_SERVER_TICK.register(server -> tick());
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> TASKS.clear());
	}

	/** @param ticks 0 — в конце этого же тика */
	static void in(int ticks, Runnable work) {
		TASKS.add(new Task(ticks, work));
	}

	private static void tick() {
		List<Runnable> due = new ArrayList<>();
		for (Iterator<Task> all = TASKS.iterator(); all.hasNext(); ) {
			Task task = all.next();
			if (task.wait-- <= 0) {
				due.add(task.work);
				all.remove();
			}
		}
		due.forEach(Runnable::run);
	}
}
