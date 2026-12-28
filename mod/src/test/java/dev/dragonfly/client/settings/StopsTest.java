package dev.dragonfly.client.settings;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class StopsTest {
	@Test
	void aNarrowRangeGoesByEvenSteps() {
		assertArrayEquals(new int[] {0, 1, 2, 3, 4}, Stops.of(0, 4, 0).all());
		assertEquals(60, Stops.of(0, 300, 100).last());
		assertArrayEquals(new int[] {-7, -5, 0, 5, 10}, Arrays.stream(Stops.of(-7, 293, 0).all()).limit(5).toArray());
	}

	@Test
	void aWideRangeGoesByOneTwoFive() {
		int[] all = Stops.of(1, 1 << 20, 32_768).all();
		assertArrayEquals(new int[] {1, 2, 5, 10, 20, 50, 100}, Arrays.copyOf(all, 7));
		assertTrue(Arrays.binarySearch(all, 32_768) >= 0, "нет обычного");
		assertEquals(1 << 20, all[all.length - 1]);
		assertArrayEquals(new int[] {-2000, -1000, -500}, Arrays.copyOf(Stops.of(-2000, 2000, 0).all(), 3));
	}

	@Test
	void theWidestRangeDoesNotOverflow() {
		int[] all = Stops.of(Integer.MIN_VALUE, Integer.MAX_VALUE, 0).all();
		assertEquals(Integer.MIN_VALUE, all[0]);
		assertEquals(Integer.MAX_VALUE, all[all.length - 1]);
		assertTrue(Arrays.binarySearch(all, 0) > 0);
	}

	/** Вписанное от руки стоит между делениями, и чем больше число, тем правее бегунок. */
	@Test
	void everyNumberHasItsPlace() {
		Stops stops = Stops.of(1, 100_000, 300);
		double before = -1;
		for (int value = 1; value <= 100_000; value += 7) {
			double at = stops.at(value);
			assertTrue(at > before && at <= stops.last(), "место " + at + " у числа " + value);
			before = at;
		}
		for (int i = 0; i <= stops.last(); i++) {
			assertEquals(i, stops.at(stops.all()[i]));
		}
		assertEquals(0, Stops.of(5, 5, 5).at(5));
	}
}
