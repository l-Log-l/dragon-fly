package dev.dragonfly.construct;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Докуда слышен удар и как от него трясёт. */
class TremorTest {
	/** Такое тело упало с такой высоты при тяготении движка, 10 блоков/с². */
	private static Tremor fall(double mass, double height) {
		return new Tremor(mass * 10 * height, mass);
	}

	/** Упавший с метра блок только стучит, и слышно это рядом. А с десяти он уже гремит, но трясёт едва-едва. */
	@Test
	void aBlockOnlyKnocks() {
		Tremor low = fall(2600, 1), high = fall(2600, 10);
		assertTrue(low.carries() > 15 && low.carries() < 25 && low.loud() > 0.5, low.carries() + " блоков, громкость " + low.loud());
		assertEquals(0, low.felt(1));
		assertEquals(0, low.rumbles());
		assertTrue(high.rumbles() > high.carries() && high.loud() > low.loud());
		assertTrue(high.felt(5) < 0.15, "" + high.felt(5));
	}

	/** Куб обсидиана 3×3×3 с полусотни блоков: рядом гремит и ощутимо трясёт, за сотню блоков — едва. */
	@Test
	void aCubeOfObsidianIsFeltNearby() {
		Tremor cube = fall(7e4, 50);
		assertTrue(cube.loud() == 1 && cube.carries() > 90 && cube.rumbles() > 150, cube.carries() + " и " + cube.rumbles());
		assertTrue(cube.felt(10) > 0.4 && cube.felt(10) < 0.9, "" + cube.felt(10));
		assertTrue(cube.felt(100) > 0 && cube.felt(100) < 0.1, "" + cube.felt(100));
		assertTrue(cube.rate() > 7 && cube.rate() < 12 && cube.fade() > 0.3 && cube.fade() < 0.6);
	}

	/** Чем дальше, тем слабее, а там, докуда весть уже не посылают, нет ничего: ни дрожи, ни звука. */
	@Test
	void itFadesWithDistance() {
		for (double mass = 0.1; mass < 1e9; mass *= 3) {
			double loud = 0, carries = 0;
			for (double height = 0.01; height < 1000; height *= 3) {
				Tremor fall = fall(mass, height);
				double last = 1;
				for (double far = 0; far < 300; far += 7) {
					double felt = fall.felt(far);
					assertTrue(felt >= 0 && felt <= last, mass + " с " + height);
					last = felt;
				}
				if (fall.reach() < Tremor.FAR) {
					assertEquals(0, fall.felt(fall.reach() + 0.01), 1e-9);
				}
				assertTrue(fall.reach() >= Math.max(fall.carries(), fall.rumbles()) && fall.reach() <= Tremor.FAR, fall.toString());
				assertTrue(fall.loud() >= loud && fall.loud() <= 1 && fall.carries() >= carries, fall.toString());
				assertEquals(fall.energy() < Tremor.QUIET, fall.reach() == 0, fall.toString());
				loud = fall.loud();
				carries = fall.carries();
			}
		}
	}
}
