package dev.dragonfly.construct;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;

/** Сетка поиска отвечает то же, что и перебор всех подряд. */
class NestsTest {
	private static final class Settler implements Nests.Settler {
		private final Nests.Spot spot = new Nests.Spot();
		private AABB bounds;

		@Override
		public AABB bounds() {
			return bounds;
		}

		@Override
		public Nests.Spot spot() {
			return spot;
		}
	}

	private static AABB somewhere(Random random, double spread, double most) {
		double x = (random.nextDouble() - 0.5) * spread, y = (random.nextDouble() - 0.5) * spread, z = (random.nextDouble() - 0.5) * spread;
		return new AABB(x, y, z, x + random.nextDouble() * most, y + random.nextDouble() * most, z + random.nextDouble() * most);
	}

	/** От песчинки до острова, у нуля и у края мира: переезжают, растут, уходят и возвращаются. */
	@Test
	void it_finds_what_a_plain_search_finds() {
		Random random = new Random(7);
		for (double far : new double[] {0, 29_999_900}) {
			Nests<Settler> nests = new Nests<>();
			List<Settler> all = new ArrayList<>();
			for (int step = 0; step < 4000; step++) {
				int act = random.nextInt(8);
				if (all.isEmpty() || act == 0) {
					all.add(new Settler());
				}
				Settler one = all.get(random.nextInt(all.size()));
				if (act == 1 && one.bounds != null) {
					nests.leave(one);
					all.remove(one);
				} else {
					one.bounds = somewhere(random, 90, Math.pow(2, random.nextInt(10) - 1)).move(far, 0, -far);
					nests.settle(one);
				}
				for (Settler each : List.copyOf(all)) {
					if (each.bounds == null) {
						all.remove(each);
					}
				}
				AABB asked = somewhere(random, 100, Math.pow(2, random.nextInt(9) - 2)).move(far, 0, -far);
				List<Settler> found = new ArrayList<>();
				nests.near(asked, found::add);
				Set<Settler> truth = new HashSet<>(all.stream().filter(each -> each.bounds.intersects(asked)).toList());
				assertEquals(truth, new HashSet<>(found));
				assertEquals(truth.size(), found.size(), "каждого — по разу");
				double x = asked.minX, y = asked.minY, z = asked.minZ;
				List<Settler> about = nests.about(x, y, z);
				assertTrue(about.containsAll(all.stream().filter(each -> each.bounds.contains(x, y, z)).toList()));
				assertEquals(about.size(), new HashSet<>(about).size());
			}
		}
	}

	/** Куча из тысячи: вокруг одного места перебирают соседей, а не всю тысячу. */
	@Test
	void a_heap_is_not_searched_whole() {
		Nests<Settler> nests = new Nests<>();
		for (int i = 0; i < 1000; i++) {
			Settler one = new Settler();
			double x = i % 5 * 3, y = i / 25 * 3, z = i / 5 % 5 * 3;
			one.bounds = new AABB(x, y, z, x + 3, y + 3, z + 3);
			nests.settle(one);
		}
		assertTrue(nests.about(7, 50, 7).size() <= 27);
	}
}
