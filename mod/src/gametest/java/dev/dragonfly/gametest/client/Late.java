package dev.dragonfly.gametest.client;

import java.util.ArrayList;
import java.util.List;

/** Сеть, которая опаздывает по просьбе проверки: вести о движении конструкций копятся, пока их не отпустят. Остальное приходит как обычно. */
public final class Late {
	private static final List<Runnable> WAITING = new ArrayList<>();
	private static boolean shut;

	private Late() {
	}

	/** Пришла весть. */
	public static void pass(Runnable news) {
		if (shut) {
			WAITING.add(news);
		} else {
			news.run();
		}
	}

	static void shut() {
		shut = true;
	}

	/** Столько самых давних вестей доходит, остальные ждут дальше. */
	static void let(int count) {
		for (; count > 0 && !WAITING.isEmpty(); count--) {
			WAITING.removeFirst().run();
		}
	}

	static void open() {
		shut = false;
		let(WAITING.size());
	}
}
