package dev.dragonfly.construct;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class PlacementTest {
	/** Куда смотрят оси — целыми числами: так одинаковые повороты и записаны одинаково. */
	private static String axes(Quaterniond turn) {
		StringBuilder all = new StringBuilder();
		for (Vector3d axis : new Vector3d[] {new Vector3d(1, 0, 0), new Vector3d(0, 1, 0), new Vector3d(0, 0, 1)}) {
			turn.transform(axis);
			for (double part : new double[] {axis.x, axis.y, axis.z}) {
				assertEquals(Math.rint(part), part, 1e-9, "не вровень с блоками: " + axis);
				all.append((int) Math.rint(part)).append(' ');
			}
		}
		return all.toString();
	}

	/** Выровненная конструкция стоит вровень с блоками, а довернуть её пришлось не больше, чем до любого другого такого положения. */
	@Test
	void the_nearest_square_turn_is_the_nearest() {
		Random random = new Random(7);
		Set<String> met = new HashSet<>();
		for (int i = 0; i < 20_000; i++) {
			Quaterniond turn = new Quaterniond(random.nextGaussian(), random.nextGaussian(), random.nextGaussian(), random.nextGaussian()).normalize(), square = Placement.square(turn);
			met.add(axes(square));
			// дальше всего от всех двадцати четырёх — 62,8°
			double left = 2 * Math.acos(Math.min(1, Math.abs(square.dot(turn))));
			assertTrue(left <= Math.toRadians(62.81), "довернул на " + Math.toDegrees(left));
			assertEquals(axes(square), axes(Placement.square(square)));
			assertEquals(1, Math.abs(Placement.square(new Quaterniond(turn).mul(-1)).dot(square)), 1e-9);
		}
		assertEquals(24, met.size());
	}

	/** Чуть наклонённую ставит прямо, а не на бок. */
	@Test
	void a_slight_tilt_is_levelled() {
		assertEquals(axes(new Quaterniond()), axes(Placement.square(new Quaterniond().rotationXYZ(0.3, -0.4, 0.2))));
		assertEquals(axes(new Quaterniond().rotateY(Math.PI / 2)), axes(Placement.square(new Quaterniond().rotateY(1.3).rotateX(0.2))));
	}
}
