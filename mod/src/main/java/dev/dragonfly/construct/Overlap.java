package dev.dragonfly.construct;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Задевает ли прямая коробка мира коробку в осях конструкции. Две повёрнутые друг к другу коробки порознь, только если их разделяет
 * одно из пятнадцати направлений: три бока одной, три другой и девять их попарных произведений.
 */
public final class Overlap {
	private static final double EPSILON = 1e-9;

	private final double[] turn = new double[9];
	/** Половины сторон обеих коробок и путь между их серединами, в осях конструкции. */
	private double ax, ay, az, bx, by, bz, x, y, z, wayX, wayY, wayZ;
	private double enter, exit;

	/** @param local коробка от нуля конструкции */
	public static boolean touches(Frame frame, AABB world, AABB local) {
		return !Double.isNaN(meets(frame, world, Vec3.ZERO, local));
	}

	/**
	 * Когда коробка мира, пройдя {@code way}, впервые заденет коробку конструкции: доля пути; {@code NaN} — никогда.
	 *
	 * @param world где она в начале пути
	 */
	public static double meets(Frame frame, AABB world, Vec3 way, AABB local) {
		return new Overlap(frame, world, way, local).meets();
	}

	private Overlap(Frame frame, AABB world, Vec3 way, AABB local) {
		Vec3 middle = world.getCenter(), at = frame.in(middle.x, middle.y, middle.z).subtract(local.getCenter()), path = frame.turnIn(way);
		x = at.x;
		y = at.y;
		z = at.z;
		wayX = path.x;
		wayY = path.y;
		wayZ = path.z;
		ax = world.getXsize() / 2;
		ay = world.getYsize() / 2;
		az = world.getZsize() / 2;
		bx = local.getXsize() / 2;
		by = local.getYsize() / 2;
		bz = local.getZsize() / 2;
		axis(0, frame.turnIn(new Vec3(1, 0, 0)));
		axis(3, frame.turnIn(new Vec3(0, 1, 0)));
		axis(6, frame.turnIn(new Vec3(0, 0, 1)));
	}

	private void axis(int at, Vec3 way) {
		turn[at] = way.x;
		turn[at + 1] = way.y;
		turn[at + 2] = way.z;
	}

	private double meets() {
		enter = 0;
		exit = 1;
		if (!along(1, 0, 0) || !along(0, 1, 0) || !along(0, 0, 1)) {
			return Double.NaN;
		}
		for (int i = 0; i < 9; i += 3) {
			double ux = turn[i], uy = turn[i + 1], uz = turn[i + 2];
			if (!along(ux, uy, uz) || !along(0, -uz, uy) || !along(uz, 0, -ux) || !along(-uy, ux, 0)) {
				return Double.NaN;
			}
		}
		return enter;
	}

	/** Сходятся ли они вдоль этого направления, и когда. */
	private boolean along(double lx, double ly, double lz) {
		if (lx * lx + ly * ly + lz * lz < EPSILON) {
			return true;
		}
		double reach = bx * Math.abs(lx) + by * Math.abs(ly) + bz * Math.abs(lz) + ax * Math.abs(turn[0] * lx + turn[1] * ly + turn[2] * lz)
				+ ay * Math.abs(turn[3] * lx + turn[4] * ly + turn[5] * lz) + az * Math.abs(turn[6] * lx + turn[7] * ly + turn[8] * lz);
		double far = x * lx + y * ly + z * lz, way = wayX * lx + wayY * ly + wayZ * lz;
		if (Math.abs(way) < EPSILON) {
			return Math.abs(far) < reach;
		}
		double one = (-reach - far) / way, two = (reach - far) / way;
		enter = Math.max(enter, Math.min(one, two));
		exit = Math.min(exit, Math.max(one, two));
		return enter < exit;
	}
}
