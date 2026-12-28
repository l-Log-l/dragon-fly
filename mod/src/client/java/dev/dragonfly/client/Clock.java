package dev.dragonfly.client;

import java.util.Arrays;

/**
 * Какой шаг сервера показывать сейчас.
 *
 * <p>Позы приходят раз в тик, но неровно: опаздывает сеть, медлит сервер. Показывать надо ровно и без нужды не отставать. Поэтому часы
 * помнят, как приходили последние вести, и идут так, чтобы известного пути хватило, если дальше будет не хуже. Весть опоздала — часы
 * понемногу отступят, и следующего такого опоздания никто не заметит. Замедлился сервер — так же ровно замедлится и показ. Всё наладилось —
 * часы понемногу нагонят.
 */
final class Clock {
	/** По скольким последним тикам судят, чего ждать от вестей, и по скольким — о скорости сервера. */
	static final int MEMORY = 100, RECENT = 40;
	/** На сколько тиков вперёд загадывают: молчание длиннее этого заранее не покрыть. */
	private static final int AHEAD = 10;
	/** За сколько тиков часы подводятся. */
	private static final double CALM = 20;
	/** На столько шагов, самое большее, путь показывают наугад, если вестей нет. Долг возвращают понемногу, а занять снова дают, когда всё ровно. */
	static final double LOAN = 3;
	private static final double REPAY = 0.1, REFILL = 0.03;
	/** На столько за тик, самое большее, часы ускоряются: замерший корабль трогается без рывка. */
	static final double EASE = 0.2;
	/** Не сбывшуюся догадку берут назад, столько шагов за тик. */
	static final double BACK = 0.25;
	/** Отставшие ещё сильнее часы не подводят, а переставляют. */
	private static final double LOST = 40;
	/** Больше тиков за один кадр — запнулась сама игра, и вести тут ни при чём. */
	private static final int HICCUP = 3;

	/** На сколько шагов прирастал известный путь за тик: последние {@link #MEMORY} тиков по кругу, {@code oldest} — самый давний. */
	private final int[] grown = new int[MEMORY];
	private int oldest;
	/** Последний шаг, о котором рассказал сервер, и каким он был в прошлом тике. */
	private int last, seen;
	/** Обещаны ли вести и о следующем шаге. Если нет, всё стоит. */
	private boolean flows, flowed;
	private double was, now, speed, loan = LOAN;
	/** Сколько тиков прошло с последнего кадра. */
	private int undrawn;

	Clock() {
		// пока о вестях ничего не известно, на одно опоздание запас есть
		Arrays.fill(grown, 1);
		grown[MEMORY - 2] = 0;
		grown[MEMORY - 1] = 2;
	}

	/**
	 * Пришли позы шага {@code step}.
	 *
	 * @param flows ждать ли вестей и о следующем шаге
	 */
	void heard(int step, boolean flows) {
		last = step;
		this.flows = flows;
	}

	/** @param drawn был ли с прошлого тика кадр: вести приходят только между кадрами */
	void tick(boolean drawn) {
		undrawn = drawn ? 1 : undrawn + 1;
		if (flowed && undrawn <= HICCUP) {
			grown[oldest] = last - seen;
			oldest = (oldest + 1) % MEMORY;
		}
		// всё, что двигалось раньше, уже показано, и теперь часы можно поставить как угодно
		boolean fresh = flows && !flowed && now >= seen;
		seen = last;
		flowed = flows;
		was = now;
		if (!flows) {
			now++;
			speed = 1;
			return;
		}
		int silence = fresh ? 0 : silence();
		int[] least = forecast(silence);
		double rate = rate(silence), need = 0, most = Double.POSITIVE_INFINITY;
		for (int j = 1; j <= AHEAD; j++) {
			need = Math.max(need, rate * j - least[j - 1]);
		}
		if (fresh || last - now - need > LOST) {
			was = now = last - need;
			speed = 1;
		}
		double left = last - now, spare = left - need;
		for (int j = 1; j <= AHEAD; j++) {
			most = Math.min(most, (left + loan + least[j - 1]) / j);
		}
		double want = rate + (Math.abs(spare) < 0.02 ? spare : spare / CALM);
		speed = Math.max(0, Math.min(Math.min(want, most), speed + EASE));
		now += speed;
		if (now > last) {
			loan = Math.max(0, loan - REPAY);
		} else if (spare > -0.5) {
			loan = Math.min(LOAN, loan + REFILL);
		}
	}

	/** Прирост известного пути за {@code i}-й из запомненных тиков, от давних к недавним. */
	private int grown(int i) {
		return grown[(oldest + i) % MEMORY];
	}

	/** Сколько тиков подряд вестей нет. */
	private int silence() {
		int silent = 0;
		while (silent < MEMORY && grown(MEMORY - 1 - silent) == 0) {
			silent++;
		}
		return silent;
	}

	/** Сколько шагов за тик делал сервер до последней вести. */
	private double rate(int silence) {
		int steps = 0;
		for (int i = Math.max(MEMORY - silence, RECENT), left = RECENT; left > 0; left--) {
			steps += grown(--i);
		}
		return Math.min(1, (double) steps / RECENT);
	}

	/** На сколько шагов, самое меньшее, вырастал известный путь за j тиков после того, как вести промолчали столько же, сколько сейчас. */
	private int[] forecast(int silence) {
		int[] least = new int[AHEAD];
		Arrays.fill(least, 1, AHEAD, Integer.MAX_VALUE);
		for (int i = 0, silent = 0; i < MEMORY; i++) {
			silent = grown(i) > 0 ? 0 : silent + 1;
			for (int j = 1, sum = 0; silent == silence && j < AHEAD && i + j < MEMORY; j++) {
				sum += grown(i + j);
				least[j] = Math.min(least[j], sum);
			}
		}
		for (int j = 1; j < AHEAD; j++) {
			if (least[j] == Integer.MAX_VALUE) {
				// так долго они ещё не молчали: могут промолчать и ещё столько же
				least[j] = Math.max(least[j - 1], j - silence);
			}
		}
		return least;
	}

	double now() {
		return now;
	}

	/** Что показывали тиком раньше. */
	double was() {
		return was;
	}

	/**
	 * До какого шага довести показ того, о ком последняя весть была на шаге {@code step}, если уже показан {@code reached}.
	 *
	 * <p>Назад показ не идёт, кроме одного случая: его путь показали наугад, а сервер о нём промолчал, то есть он стоял. Скорость при нём может
	 * и остаться — замер весь мир или впереди не загружено, — поэтому без возврата палуба так и висела бы в стороне от настоящей.
	 */
	double goal(int step, double reached) {
		if (flows && step == last) {
			return Math.max(now, reached);
		}
		return reached > step ? Math.max(reached - BACK, step) : Math.max(Math.min(now, step), reached);
	}
}
