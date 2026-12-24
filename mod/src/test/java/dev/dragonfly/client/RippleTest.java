package dev.dragonfly.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.dragonfly.construct.Wave;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

/** Как блок подпрыгивает на волне. Те же формулы — в {@code wave.glsl}. */
class RippleTest {
	private static final double END = Wave.HOP + Wave.SETTLE, STEP = 1e-5;

	private static double speed(double since) {
		return (Ripple.hop(since + STEP / 2) - Ripple.hop(since - STEP / 2)) / STEP;
	}

	/** Блок трогается со своего места и возвращается точно на него. */
	@Test
	void a_hop_starts_and_ends_in_place() {
		assertEquals(0, Ripple.hop(-1));
		assertEquals(0, Ripple.hop(0));
		assertEquals(0, Ripple.hop(STEP), 1e-3);
		assertEquals(0, Ripple.hop(END - STEP), 1e-3);
		assertEquals(0, Ripple.hop(END));
		assertEquals(0, Ripple.hop(100));
	}

	/** Приземлившись, он приседает с той же скоростью, с какой упал: без рывка. */
	@Test
	void a_landing_has_no_jerk() {
		double before = speed(Wave.HOP - STEP), after = speed(Wave.HOP + STEP);
		assertTrue(before < -1, "падает: " + before);
		assertEquals(before, after, 0.01);
	}

	/** Прыжок — заметная доля блока, приседание куда меньше, и нигде по пути нет скачка. */
	@Test
	void a_hop_is_smooth() {
		double high = 0, low = 0, was = 0;
		for (double since = 0; since <= END + 0.01; since += 0.001) {
			double now = Ripple.hop(since);
			assertTrue(Math.abs(now - was) < 0.006, "скачок в " + since);
			high = Math.max(high, now);
			low = Math.min(low, now);
			was = now;
		}
		assertTrue(high > 0.25 && high < 0.5, "вверх на " + high);
		assertTrue(low < -0.02 && low > -0.15, "вниз на " + -low);
	}

	/** Маленькую лодку волна проходит быстро, огромный корабль не ждёт её долго, а посадка всегда короче сборки. */
	@Test
	void a_wave_never_lasts_long() {
		double was = 0;
		for (int reach = 1; reach <= 2048; reach *= 2) {
			Wave up = new Wave(BlockPos.ZERO, reach, false, true), down = new Wave(BlockPos.ZERO, reach, true, true);
			double lasts = up.length() / up.pace();
			assertTrue(lasts >= was && lasts > 0.8 && lasts < 2, reach + " блоков: " + lasts + " с");
			assertTrue(down.length() / down.pace() < lasts, "посадка дольше сборки");
			was = lasts;
		}
	}
}
