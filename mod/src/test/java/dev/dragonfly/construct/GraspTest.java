package dev.dragonfly.construct;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Как ноша идёт за рукой. */
class GraspTest {
	private static final double TICK = 0.05;
	private static final double[] WEIGHTS = {1, 2e3, 3e4, 1e6, 5e7, 2e8, 1e12};

	/** Ближе — не быстрее, рывков нет, быстрее предела — никогда. */
	@Test
	void the_speed_grows_smoothly() {
		for (double weight : WEIGHTS) {
			Grasp grasp = Grasp.of(weight);
			double before = 0;
			assertEquals(0, grasp.speed(0));
			for (double left = 0.001; left < 200; left += 0.001) {
				double now = grasp.speed(left);
				assertTrue(now >= before && now - before <= grasp.pace() * 0.001 + 1e-9, weight + " кг, осталось " + left);
				assertTrue(now <= grasp.most());
				before = now;
			}
			assertEquals(grasp.most(), before);
		}
	}

	/** Сил тормозить хватает: скорость велят раз в тик, моторы меняют её не быстрее предела, а ноша приходит на место и мимо не проскакивает. */
	@Test
	void it_can_always_stop() {
		int parts = 50;
		for (double weight : WEIGHTS) {
			Grasp grasp = Grasp.of(weight);
			double left = 100, speed = 0, most = 0, past = 0, change = grasp.push() * TICK / parts;
			for (int tick = 0; tick < 600; tick++) {
				double wants = left < 0 ? -grasp.speed(-left) : grasp.speed(left);
				for (int part = 0; part < parts; part++) {
					speed += Math.clamp(wants - speed, -change, change);
					left -= speed * TICK / parts;
				}
				most = Math.max(most, speed);
				past = Math.max(past, -left);
			}
			assertTrue(past < 0.01, weight + " кг: проскочила на " + past);
			assertTrue(Math.abs(left) < 0.001 && Math.abs(speed) < 0.001, weight + " кг: осталось " + left + ", скорость " + speed);
			assertTrue(most > grasp.most() * 0.9, weight + " кг: разогналась лишь до " + most);
		}
	}

	/** Лёгкая послушнее тяжёлой во всём, а между ними всё меняется плавно. */
	@Test
	void light_ones_obey_sooner() {
		Grasp before = Grasp.of(WEIGHTS[0]);
		for (double weight : WEIGHTS) {
			Grasp grasp = Grasp.of(weight);
			assertTrue(grasp.pace() <= before.pace() && grasp.push() <= before.push() && grasp.most() <= before.most());
			before = grasp;
		}
		assertEquals(Grasp.of(0), Grasp.of(1));
	}

	/** Поворот: дальний край идёт не быстрее, чем шла бы вся ноша по прямой, а мелочь не вертится волчком. */
	@Test
	void turning_minds_the_far_end() {
		Grasp straight = Grasp.of(1e6);
		for (double arm : new double[] {0.9, 5, 60}) {
			Grasp round = straight.round(arm);
			assertTrue(round.most() * arm <= straight.most() + 1e-9 && round.push() * arm <= straight.push() + 1e-9);
			assertTrue(round.most() <= 10);
		}
	}
}
