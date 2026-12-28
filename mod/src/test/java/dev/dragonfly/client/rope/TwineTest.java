package dev.dragonfly.client.rope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class TwineTest {
	/** Пол на нулевой высоте, шершавый, как земля. */
	private static final Twine.Ground FLOOR = (x, y, z, first, to, at, last) -> {
		if (to[at + 1] >= 0) {
			return false;
		}
		double holds = 0.7 * -to[at + 1], goesX = to[at] - x, goesZ = to[at + 2] - z, goes = Math.max(0, 1 - holds / Math.max(Math.hypot(goesX, goesZ), 1e-12));
		to[at] = x + goesX * goes;
		to[at + 1] = 0;
		to[at + 2] = z + goesZ * goes;
		return true;
	};

	private static double length(Twine twine) {
		double length = 0;
		for (int i = 1; i <= twine.links; i++) {
			length += twine.now(i).distanceTo(twine.now(i - 1));
		}
		return length;
	}

	private static double longest(Twine twine) {
		double longest = 0;
		for (int i = 1; i <= twine.links; i++) {
			longest = Math.max(longest, twine.now(i).distanceTo(twine.now(i - 1)));
		}
		return longest;
	}

	/** Успокоившись, она висит цепной линией: y = a·ch((x − x₀)/a) + c, а число a даёт её длина. */
	@Test
	void it_hangs_as_a_chain_hangs() {
		for (double[] one : new double[][] {{10, 2, 12}, {10, 0, 10.2}, {3, -4, 9}, {30, 5, 31}, {40, 0, 60}}) {
			double wide = one[0], high = one[1], length = one[2];
			Vec3 to = new Vec3(wide, high, 0);
			Twine twine = Twine.straight(Vec3.ZERO, to, (int) Math.ceil(length / 0.45));
			for (int t = 0; t < 1200; t++) {
				twine.step(Vec3.ZERO, to, length, Twine.AIRY);
			}
			assertTrue(twine.speed() < 1e-6, "всё качается: " + twine.speed());
			assertTrue(!twine.tight());
			double low = 1e-3, top = 1e6, chord = Math.sqrt(length * length - high * high);
			for (int i = 0; i < 200; i++) {
				double middle = Math.sqrt(low * top);
				if (wide / (2 * middle) > 700 || 2 * middle * Math.sinh(wide / (2 * middle)) > chord) {
					low = middle;
				} else {
					top = middle;
				}
			}
			double a = low, tilt = high / length, middle = wide / 2 - a * 0.5 * Math.log((1 + tilt) / (1 - tilt)), down = -a * Math.cosh(middle / a);
			for (int i = 0; i <= twine.links; i++) {
				Vec3 at = twine.now(i);
				// где она идёт круто, мерить надо не вниз, а поперёк
				double there = a * Math.cosh((at.x - middle) / a) + down, steep = Math.sinh((at.x - middle) / a), error = Math.abs(at.y - there) / Math.sqrt(1 + steep * steep);
				assertTrue(error < 0.02 && Math.abs(at.z) < 1e-9, wide + "×" + high + ", длина " + length + ": точка " + i + " из " + twine.links + " в " + at + ", а цепная линия на высоте " + there);
			}
			assertEquals(length, length(twine), length * 1e-5);
		}
	}

	/** Как бы её ни дёргали, вся она длиннее не становится, а замерли концы — успокаивается и сама. */
	@Test
	void it_never_stretches() {
		Random random = new Random(3);
		Vec3 from = Vec3.ZERO, to = new Vec3(20, 0, 0), way = Vec3.ZERO;
		double length = 64, one = 0, all = 0;
		Twine twine = Twine.straight(from, to, 128);
		for (int t = 0; t < 2000; t++) {
			if (t < 1000) {
				way = way.scale(0.9).add(new Vec3(random.nextGaussian(), random.nextGaussian(), random.nextGaussian()).scale(0.12));
				to = to.add(way);
				if (to.length() > 60) {
					to = to.normalize().scale(60);
					way = Vec3.ZERO;
				}
			}
			twine.step(from, to, length, Twine.AIRY);
			if (t > 20) {
				one = Math.max(one, longest(twine) / (length / twine.links) - 1);
				all = Math.max(all, length(twine) / length - 1);
			}
		}
		assertTrue(one < 0.15, "звено вытянулось на " + one);
		assertTrue(all < 0.01, "вся вытянулась на " + all);
		assertTrue(twine.speed() < 1e-5, "не успокоилась: " + twine.speed());
	}

	/** Почти натянутая идёт дугой, которую ей позволяет длина, и не дальше, куда бы ни ехали её концы. */
	@Test
	void a_tight_one_bows_as_far_as_its_length_lets_it() {
		for (double spare : new double[] {0, 1e-6, 1e-4, 1e-3, 8e-3}) {
			double most = 16 * Math.sqrt(3 * spare / 8), seen = 0, dropped = 0;
			Twine twine = Twine.straight(Vec3.ZERO, new Vec3(16, 0, 0), 36);
			for (int t = 0; t < 900; t++) {
				double turn = Math.min(t, 600) * 0.05;
				Vec3 from = new Vec3(Math.sin(turn) * 2, turn, Math.cos(turn * 0.7)), to = from.add(16 * Math.cos(turn * 0.2), 0, 16 * Math.sin(turn * 0.2));
				twine.step(from, to, 16 * (1 + spare), Twine.AIRY);
				assertTrue(twine.tight());
				for (int i = 0; i <= twine.links; i++) {
					seen = Math.max(seen, twine.now(i).distanceTo(from.lerp(to, (double) i / twine.links)));
				}
				dropped = from.lerp(to, 0.5).y - twine.now(18).y;
			}
			assertTrue(seen <= most + 1e-6, "запас " + spare + ": отошла на " + seen + " вместо " + most);
			assertEquals(most, dropped, most * 0.02 + 1e-6, "провисла");
			assertEquals(16 * (1 + spare), length(twine), 16 * 2e-4);
		}
	}

	/** Её подтянули и отпустили: из цепочки в дугу и обратно она переходит без скачка. */
	@Test
	void it_turns_from_a_chain_into_a_bow_smoothly() {
		Vec3 to = new Vec3(12, 1, 0);
		double chord = to.length(), length = chord * 1.03;
		Twine twine = Twine.straight(Vec3.ZERO, to, 28);
		for (int t = 0; t < 600; t++) {
			twine.step(Vec3.ZERO, to, length, Twine.AIRY);
		}
		boolean bowed = false;
		for (int t = 0; t < 400; t++) {
			length = Math.max(chord, length + (t < 200 ? -0.004 : 0.004));
			twine.step(Vec3.ZERO, to, length, Twine.AIRY);
			bowed |= twine.tight();
			assertTrue(twine.speed() < 0.16, "скачок на " + twine.speed() + " в тике " + t);
			assertTrue(length(twine) < length * 1.004, "вытянулась до " + length(twine) + " вместо " + length);
		}
		assertTrue(bowed && !twine.tight());
	}

	/** Лишняя ложится на пол петлями, не проваливается сквозь него и затихает. */
	@Test
	void a_loose_one_lies_on_the_floor_in_curls() {
		for (int seed = 0; seed < 6; seed++) {
			Vec3 from = new Vec3(0, 0.5, 0), to = new Vec3(5, 0.5, 0);
			Twine twine = Twine.loose(from, to, 15, 33, seed);
			int calm = -1;
			for (int t = 0; t < 400; t++) {
				twine.step(from, to, 15, FLOOR);
				calm = twine.speed() < 3e-3 ? calm < 0 ? t : calm : -1;
			}
			for (int i = 0; i <= twine.links; i++) {
				assertTrue(twine.now(i).y >= 0, "провалилась: " + twine.now(i));
			}
			assertTrue(calm > 0 && calm < 200, "затихла на тике " + calm + ", скорость " + twine.speed());
			assertTrue(length(twine) > 15 * 0.8, "скомкалась до " + length(twine));
		}
	}

	/** Свободный конец хлещет, но цепочка остаётся целой и повисает прямо вниз. */
	@Test
	void a_cut_one_whips_and_hangs_down() {
		Twine twine = Twine.straight(Vec3.ZERO, new Vec3(6, 0, 0), 14);
		for (int i = 1; i <= 14; i++) {
			twine.pace(i, new Vec3(-0.02 * i, 0.01 * i, 0.004 * i));
		}
		for (int t = 0; t < 1200; t++) {
			twine.step(Vec3.ZERO, null, 6, Twine.AIRY);
			assertTrue(length(twine) < 6 * 1.05, "вытянулась до " + length(twine));
		}
		assertTrue(twine.now(14).distanceTo(new Vec3(0, -6, 0)) < 0.05, "конец в " + twine.now(14));
	}

	/** На ходу верёвку относит назад: чем быстрее, тем дальше. */
	@Test
	void the_wind_carries_it_back() {
		double[] back = new double[3];
		for (int k = 0; k < 3; k++) {
			double speed = new double[] {0.1, 1, 2}[k];
			Twine twine = Twine.straight(Vec3.ZERO, new Vec3(0, -5, 0), 12);
			for (int t = 1; t <= 600; t++) {
				twine.step(new Vec3(t * speed, 0, 0), null, 5, Twine.AIRY);
			}
			back[k] = Math.toDegrees(Math.atan2(600 * speed - twine.now(12).x, -twine.now(12).y));
		}
		assertTrue(back[0] < 2 && back[1] > 20 && back[1] < 45 && back[2] > back[1] + 15, "отнесло на " + java.util.Arrays.toString(back));
	}
}
