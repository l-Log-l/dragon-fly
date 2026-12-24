package dev.dragonfly.construct;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.junit.jupiter.api.Test;

/** Где конструкция окажется, если лететь, как летела. */
class FrameTest {
	private static final Frame START = new Frame(100, 64, -200, new Quaterniond().rotationXYZ(0.3, 1.1, -0.4));
	private static final Vec3 VELOCITY = new Vec3(8, -3, 5), SPIN = new Vec3(0.4, 1.5, -0.7), CENTER = new Vec3(3, -2, 7), EDGE = new Vec3(-20, 5, 4);

	private static void near(Vec3 expected, Vec3 actual, double most) {
		assertEquals(0, expected.distanceTo(actual), most, expected + " и " + actual);
	}

	/** Центр масс летит по прямой, а остальное вертится вокруг него: край идёт со скоростью, которая складывается из обеих. */
	@Test
	void it_turns_about_its_center() {
		Frame later = START.onward(VELOCITY, SPIN, CENTER, 0.5);
		near(START.out(CENTER.x, CENTER.y, CENTER.z).add(VELOCITY.scale(0.5)), later.out(CENTER.x, CENTER.y, CENTER.z), 1e-9);
		double soon = 1e-6;
		Vec3 edge = START.out(EDGE.x, EDGE.y, EDGE.z), arm = edge.subtract(START.out(CENTER.x, CENTER.y, CENTER.z));
		near(VELOCITY.add(SPIN.cross(arm)), START.onward(VELOCITY, SPIN, CENTER, soon).out(EDGE.x, EDGE.y, EDGE.z).subtract(edge).scale(1 / soon), 1e-3);
	}

	/** Два коротких пути подряд — то же, что один длинный, а назад — то же место. */
	@Test
	void parts_of_the_way_add_up() {
		Frame whole = START.onward(VELOCITY, SPIN, CENTER, 0.7), parts = START.onward(VELOCITY, SPIN, CENTER, 0.3).onward(VELOCITY, SPIN, CENTER, 0.4);
		near(whole.out(EDGE.x, EDGE.y, EDGE.z), parts.out(EDGE.x, EDGE.y, EDGE.z), 1e-9);
		near(START.out(EDGE.x, EDGE.y, EDGE.z), whole.onward(VELOCITY, SPIN, CENTER, -0.7).out(EDGE.x, EDGE.y, EDGE.z), 1e-9);
	}

	/** Без вращения она просто сдвигается, а стоящая остаётся где была. */
	@Test
	void without_spin_it_only_shifts() {
		near(START.out(EDGE.x, EDGE.y, EDGE.z).add(VELOCITY), START.onward(VELOCITY, Vec3.ZERO, CENTER, 1).out(EDGE.x, EDGE.y, EDGE.z), 1e-9);
		near(START.out(EDGE.x, EDGE.y, EDGE.z), START.onward(Vec3.ZERO, Vec3.ZERO, CENTER, 5).out(EDGE.x, EDGE.y, EDGE.z), 1e-9);
	}
}
