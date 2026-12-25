package dev.dragonfly.client.rubble;

import dev.dragonfly.construct.Frame;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Очертание повёрнутой коробки, если смотреть на неё вдоль заданного направления.
 *
 * <p>Это выпуклый многоугольник, а стороны у него — проекции её рёбер: не больше трёх пар, и в каждой они параллельны.
 */
final class Outline {
	private static final Vec3[] AXES = {new Vec3(1, 0, 0), new Vec3(0, 1, 0), new Vec3(0, 0, 1)};

	private final Vec3 middle;
	/** Рёбра коробки в мире, единичные, и её полуразмеры вдоль них. */
	private final Vec3[] edges = new Vec3[3];
	private final double[] halves;
	private final Vec3 up;
	/** Куда смотрит каждая пара сторон и далеко ли до них от середины. У ребра вдоль взгляда стороны нет. */
	private final Vec3[] sides = new Vec3[3];
	private final double[] far = new double[3];

	Outline(Frame frame, AABB box, Vec3 up) {
		this.up = up;
		Vec3 center = box.getCenter();
		middle = frame.out(center.x, center.y, center.z);
		halves = new double[] {box.getXsize() / 2, box.getYsize() / 2, box.getZsize() / 2};
		for (int i = 0; i < 3; i++) {
			edges[i] = frame.turnOut(AXES[i]);
		}
		for (int i = 0; i < 3; i++) {
			Vec3 side = up.cross(edges[i]);
			if (side.lengthSqr() < 1e-8) {
				continue;
			}
			sides[i] = side.normalize();
			for (int j = 0; j < 3; j++) {
				far[i] += halves[j] * Math.abs(edges[j].dot(sides[i]));
			}
		}
	}

	/** Сколько от этого места до края в эту сторону. Если оно само за краем — ноль. */
	double reach(Vec3 from, Vec3 way) {
		Vec3 aside = from.subtract(middle);
		double least = Double.MAX_VALUE;
		for (int i = 0; i < 3; i++) {
			if (sides[i] != null) {
				double go = way.dot(sides[i]), now = aside.dot(sides[i]);
				if (Math.abs(go) > 1e-9) {
					least = Math.min(least, (far[i] - Math.signum(go) * now) / Math.abs(go));
				} else if (Math.abs(now) > far[i]) {
					return 0;
				}
			}
		}
		return Math.max(least, 0);
	}

	/** Куда смотрит та сторона, у которой это место: чья она, видно по тому, до какой ближе всего. */
	Vec3 side(Vec3 edge) {
		Vec3 aside = edge.subtract(middle), best = up;
		double least = Double.MAX_VALUE;
		for (int i = 0; i < 3; i++) {
			if (sides[i] != null) {
				double now = aside.dot(sides[i]), gap = Math.abs(far[i] - Math.abs(now));
				if (gap < least) {
					least = gap;
					best = now < 0 ? sides[i].reverse() : sides[i];
				}
			}
		}
		return best;
	}

	/** На сколько коробка возвышается над этим местом. {@code NaN} — её над ним нет. */
	double top(Vec3 from) {
		Vec3 aside = from.subtract(middle);
		double enter = Double.NEGATIVE_INFINITY, leave = Double.POSITIVE_INFINITY;
		for (int i = 0; i < 3; i++) {
			double go = up.dot(edges[i]), now = aside.dot(edges[i]);
			if (Math.abs(go) > 1e-9) {
				double one = (-halves[i] - now) / go, other = (halves[i] - now) / go;
				enter = Math.max(enter, Math.min(one, other));
				leave = Math.min(leave, Math.max(one, other));
			} else if (Math.abs(now) > halves[i]) {
				return Double.NaN;
			}
		}
		return enter > leave ? Double.NaN : leave;
	}
}
