package dev.dragonfly.client;

/**
 * Какой шаг сервера показывать сейчас.
 *
 * <p>Позы приходят раз в тик, но неровно. Показывать надо между двумя уже известными, поэтому часы отстают: на шаг и ещё на
 * столько, сколько пакеты сейчас гуляют. Подводятся они понемногу — рывка не видно.
 */
final class Clock {
	/** Дальше этого часы не подводят, а переставляют. */
	private static final double LOST = 5;
	/** Во сколько пакетов усредняется доставка. */
	private static final double MEMORY = 10;
	/** Насколько часы могут спешить или отставать, пока их подводят. */
	private static final double HURRY = 0.1;

	private int ticks;
	private boolean set;
	/** На сколько шаг сервера впереди счётчика тиков клиента, в среднем, и насколько это гуляет. */
	private double ahead, jitter;
	private double was, now;

	/** Пришли позы шага {@code step}. */
	void heard(int step) {
		double off = step - ticks - ahead;
		if (!set || Math.abs(off) > LOST) {
			ahead = step - ticks;
			jitter = 0.5;
			was = now = goal();
			set = true;
			return;
		}
		ahead += off / MEMORY;
		jitter += (Math.abs(off) - jitter) / MEMORY;
	}

	void tick() {
		ticks++;
		was = now;
		now++;
		double error = goal() - now;
		now = Math.abs(error) > LOST ? goal() : now + Math.clamp(error * HURRY, -HURRY, HURRY);
	}

	private double goal() {
		return ticks + ahead - 1 - 2 * jitter;
	}

	double now() {
		return now;
	}

	/** Что показывали тиком раньше. */
	double was() {
		return was;
	}
}
