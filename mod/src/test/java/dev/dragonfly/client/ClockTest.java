package dev.dragonfly.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

/** Часы показа идут ровно, даже когда вести с сервера приходят неровно. */
class ClockTest {
	/** Игрок, который смотрит на летящий корабль, и дорога, по которой к нему идут вести. */
	private static final class Viewer {
		private final Clock clock = new Clock();
		private int sent = 1000;
		/** Скорость показа, шагов за тик; самый большой её скачок, самые быстрый и медленный тик, самая дальняя догадка — с последнего {@link #watch}. */
		private double speed = 1, jerk, slowest, fastest, guess;

		/** Перед тиком пришло столько вестей. */
		void tick(int news) {
			tick(news, true);
		}

		void tick(int news, boolean drawn) {
			sent += news;
			if (news > 0) {
				clock.heard(sent, true);
			}
			clock.tick(drawn);
			double was = speed;
			speed = clock.now() - clock.was();
			assertTrue(speed >= 0, "показ пошёл назад: " + speed);
			assertTrue(speed - was <= Clock.EASE + 1e-9, "рванул с " + was + " до " + speed);
			assertTrue(-late() <= Clock.LOAN, "догадка зашла на " + -late());
			jerk = Math.max(jerk, Math.abs(speed - was));
			slowest = Math.min(slowest, speed);
			fastest = Math.max(fastest, speed);
			guess = Math.max(guess, -late());
		}

		/** На сколько шагов показ отстал от последней вести. */
		double late() {
			return sent - clock.now();
		}

		Viewer steady(int ticks) {
			for (int i = 0; i < ticks; i++) {
				tick(1);
			}
			return this;
		}

		/** Столько тиков вестей нет, а потом они приходят все разом. */
		Viewer stall(int ticks) {
			for (int i = 0; i < ticks; i++) {
				tick(0);
			}
			tick(ticks + 1);
			return this;
		}

		Viewer watch() {
			jerk = guess = 0;
			slowest = Double.POSITIVE_INFINITY;
			fastest = 0;
			return this;
		}
	}

	/** Привыкли, что вести приходят вовремя. */
	private static Viewer settled() {
		return new Viewer().steady(2 * Clock.MEMORY).watch();
	}

	/** Вести идут ровно — и показывают самую последнюю, тик в тик. */
	@Test
	void steady_news_are_shown_at_once() {
		Viewer viewer = settled().steady(100);
		assertEquals(0, viewer.late());
		assertEquals(0, viewer.jerk);
	}

	/** Одна весть опоздала на тик: корабль не замирает, а чуть сбавляет ход. */
	@Test
	void a_late_step_is_hardly_seen() {
		Viewer viewer = settled().stall(1).steady(300);
		assertTrue(viewer.jerk < 0.15 && viewer.guess <= 1, viewer.jerk + ", наугад " + viewer.guess);
		assertEquals(0, viewer.late(), 1e-9, "и больше не отстаёт");
	}

	/** Сколько бы вести ни молчали, рывков нет: это проверяет каждый тик. А когда всё наладилось, показ нагоняет. */
	@Test
	void after_a_stall_it_catches_up() {
		for (int ticks = 2; ticks <= 40; ticks++) {
			assertEquals(0, settled().stall(ticks).steady(400).late(), 0.05, "молчали " + ticks);
		}
	}

	/** После совсем долгого молчания нагонять поздно: корабль сразу там, где он сейчас. */
	@Test
	void after_a_long_silence_it_jumps() {
		Viewer viewer = settled();
		for (int i = 0; i < 200; i++) {
			viewer.tick(0);
		}
		viewer.speed = 1;
		viewer.tick(201);
		assertTrue(viewer.late() < 12, "отстаёт на " + viewer.late());
		assertEquals(0, viewer.steady(400).late(), 0.05);
	}

	/** Раз сеть замирает на несколько тиков, показ отступает на столько же, и следующей такой остановки уже не видно. */
	@Test
	void the_same_stall_is_not_seen_twice() {
		for (int ticks = 1; ticks <= 6; ticks++) {
			Viewer viewer = settled().stall(ticks).steady(80).watch();
			for (int i = 0; i < 5; i++) {
				viewer.stall(ticks).steady(60);
			}
			assertTrue(viewer.jerk < 0.05 && viewer.slowest > 0.95, ticks + ": скачок " + viewer.jerk + ", тише всего " + viewer.slowest);
			assertTrue(viewer.guess < 0.05, ticks + ": наугад " + viewer.guess);
		}
	}

	/** Сервер не успевает — всё летит медленнее, но так же ровно, и почти всегда по правде, а не наугад. */
	@Test
	void a_slow_server_means_slow_motion() {
		for (int every = 2; every <= 6; every++) {
			Viewer viewer = settled();
			for (int i = 0; i < 400; i++) {
				if (i == 200) {
					viewer.watch();
				}
				viewer.tick(i % every == 0 ? 1 : 0);
			}
			double even = 1.0 / every;
			assertTrue(viewer.slowest > even * 0.85 && viewer.fastest < even * 1.15, every + ": от " + viewer.slowest + " до " + viewer.fastest);
			assertTrue(viewer.guess < 0.15, every + ": наугад " + viewer.guess);
		}
	}

	/** Каждый двадцатый тик у сервера лишний. */
	@Test
	void a_slightly_slow_server_is_not_seen() {
		Viewer viewer = settled();
		for (int i = 0; i < 400; i++) {
			viewer.tick(i % 20 == 0 ? 0 : 1);
		}
		assertTrue(viewer.jerk < 0.15 && viewer.slowest > 0.85, "скачок " + viewer.jerk + ", тише всего " + viewer.slowest);
	}

	/** Крушение: сервер вязнет, а потом навёрстывает. Показ за ним не прыгает. */
	@Test
	void a_crash_ends_without_a_jump() {
		Viewer viewer = settled();
		Random random = new Random(9);
		for (int i = 0; i < 12; i++) {
			viewer.tick(1);
			for (int j = 2 + random.nextInt(3); j > 0; j--) {
				viewer.tick(0);
			}
		}
		for (int i = 0; i < 12; i++) {
			viewer.tick(3);
		}
		viewer.steady(60);
		assertTrue(viewer.fastest < 2, "проматывает в " + viewer.fastest + " раза быстрее");
		viewer.steady(400);
		assertEquals(0, viewer.late(), 0.05);
	}

	/** Пока всё стояло, сервер молчал. Тронулся корабль — его видно в тот же тик, сколько бы тишина ни длилась и как бы ни сбились часы. */
	@Test
	void after_silence_motion_starts_at_once() {
		for (int silence : new int[] {1, 2, 5, 50, 5000}) {
			for (int skew : new int[] {-1, 0, 30}) {
				Viewer viewer = settled();
				viewer.clock.heard(++viewer.sent, false);
				for (int i = 0; i < silence; i++) {
					viewer.clock.tick(true);
				}
				viewer.speed = 1;
				viewer.sent += Math.max(silence + skew, 1) - 1;
				viewer.tick(1);
				assertEquals(0, viewer.late(), 1e-9, "молчал " + silence + ", сбился на " + skew);
				assertEquals(1, viewer.speed, 1e-9);
			}
		}
	}

	/** Показали наугад, а сервер, оказывается, замер: показ понемногу возвращается к последней вести и дальше не уходит. */
	@Test
	void a_wrong_guess_is_taken_back() {
		Viewer viewer = settled();
		for (int i = 0; i < 5; i++) {
			viewer.tick(0);
		}
		double shown = viewer.clock.goal(viewer.sent, viewer.clock.now());
		assertTrue(shown > viewer.sent + 1, "наугад не показали: " + (shown - viewer.sent));
		viewer.clock.heard(viewer.sent, false);
		for (int i = 0; i < Clock.LOAN / Clock.BACK; i++) {
			viewer.clock.tick(true);
			double next = viewer.clock.goal(viewer.sent, shown);
			assertTrue(next <= shown && next >= shown - Clock.BACK, "с " + shown + " до " + next);
			shown = next;
		}
		assertEquals(viewer.sent, shown);
	}

	/** Запнулась сама игра: десять тиков за один кадр. О сети это ничего не говорит. */
	@Test
	void a_hiccup_of_the_game_is_not_blamed_on_news() {
		Viewer viewer = settled();
		viewer.tick(10);
		for (int i = 1; i < 10; i++) {
			viewer.tick(0, false);
		}
		viewer.steady(40);
		assertTrue(viewer.late() < 2, "отстаёт на " + viewer.late());
	}

	/** Дрожащая сеть и потери: показ почти не меняет ход и отстаёт не больше, чем вести опаздывают. */
	@Test
	void noise_is_smoothed_out() {
		for (int seed = 0; seed < 20; seed++) {
			Random random = new Random(seed);
			double shake = random.nextDouble() * 3;
			Viewer viewer = new Viewer();
			int arrived = 0;
			double latest = 0;
			for (int tick = 0, step = 0; tick < 2000; tick++) {
				for (; latest <= tick; step++) {
					latest = Math.max(latest, step + random.nextDouble() * shake);
					if (latest > tick) {
						break;
					}
					arrived++;
				}
				viewer.tick(arrived);
				arrived = 0;
				if (latest > tick) {
					arrived = 1;
					step++;
				}
				if (tick == 300) {
					viewer.watch();
				}
			}
			assertTrue(viewer.jerk < 0.35, "дрожь " + shake + ": скачок " + viewer.jerk);
			assertTrue(viewer.late() < shake + 2, "дрожь " + shake + ": отстаёт на " + viewer.late());
		}
	}
}
