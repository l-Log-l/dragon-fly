package dev.dragonfly.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.dragonfly.construct.Frame;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

/** Где окажется конструкция, весть о которой опоздала. */
class FlightTest {
	private static final Frame START = Frame.at(10, 70, -5);

	private static Flight after(double... speeds) {
		Flight flight = Flight.NONE;
		for (double speed : speeds) {
			flight = flight.next(new Vec3(0, speed, 0), new Vec3(0, speed / 10, 0), Vec3.ZERO, flight == Flight.NONE ? 7 : 1);
		}
		return flight;
	}

	private static double risen(Flight flight, double steps) {
		return flight.after(START, steps, Vec3.ZERO).y - START.y;
	}

	/** Летела ровно — и дальше летит ровно. Падала всё быстрее — разгона наугад не прибавляют. */
	@Test
	void it_flies_as_it_flew() {
		assertEquals(-1, risen(after(-10, -10), 2), 1e-9);
		assertEquals(-1, risen(after(-8, -10), 2), 1e-9);
		assertEquals(-1, risen(after(-10), 2), 1e-9);
	}

	/** Тормозила — тормозит и дальше, но назад не поедет. */
	@Test
	void who_slowed_down_slows_down_further() {
		// 10, 8, а дальше 6: за шаг пройдёт в среднем на семи
		assertEquals(-7 / 20.0, risen(after(-10, -8), 1), 1e-9);
		// с 2 встанет через четверть шага
		assertEquals(-2 / 20.0 / 8, risen(after(-10, -2), 1), 1e-9);
		assertEquals(-2 / 20.0 / 8, risen(after(-10, -2), 3), 1e-9);
		assertEquals(0, risen(after(-10, 0), 3), 1e-9);
	}

	/** Отскочила — летит туда, куда отскочила. */
	@Test
	void after_a_bounce_it_flies_away() {
		assertEquals(3 / 20.0, risen(after(-10, 3), 1), 1e-9);
	}

	/** Вращение затухает так же. */
	@Test
	void spin_calms_down_too() {
		assertEquals(Math.toDegrees(0.7 / 20), START.yawTo(after(-10, -8).after(START, 1, Vec3.ZERO)), 1e-4);
	}
}
