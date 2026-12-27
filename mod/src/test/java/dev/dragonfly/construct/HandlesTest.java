package dev.dragonfly.construct;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class HandlesTest {
	/** Одно место не достаётся двоим, номер не повторяется, а освободившееся место отдыхает: о прежнем жильце игроки узнают не сразу. */
	@Test
	void a_place_rests_before_it_serves_again() {
		Handles handles = new Handles();
		Random random = new Random(5);
		Map<Integer, Long> living = new HashMap<>();
		Map<Integer, Integer> left = new HashMap<>();
		Set<Long> seen = new HashSet<>();
		int widest = 0;
		for (int tick = 0; tick < 3000; tick++) {
			handles.tick();
			for (int i = random.nextInt(6); i > 0; i--) {
				long handle = handles.next();
				int place = (int) handle;
				assertTrue(handle > 0 && seen.add(handle));
				assertFalse(living.containsKey(place), "место занято");
				assertTrue(tick - left.getOrDefault(place, -Handles.REST) >= Handles.REST, "место не отдохнуло");
				living.put(place, handle);
				widest = Math.max(widest, place);
			}
			while (living.size() > 50) {
				int place = living.keySet().stream().skip(random.nextInt(living.size())).findFirst().orElseThrow();
				handles.release(living.remove(place));
				left.put(place, tick);
			}
		}
		assertTrue(widest < 50 + 6 * (Handles.REST + 1), "мест " + widest);
	}

	/** И в тот же тик, когда место освободилось, новый жилец получает другое. */
	@Test
	void a_newcomer_does_not_take_a_warm_place() {
		Handles handles = new Handles();
		long first = handles.next();
		handles.release(first);
		long second = handles.next();
		assertEquals((int) first + 1, (int) second);
		for (int i = 0; i < Handles.REST; i++) {
			handles.tick();
		}
		assertEquals((int) first, (int) handles.next());
	}
}
