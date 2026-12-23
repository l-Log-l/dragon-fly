package dev.dragonfly.client.render;

/** Плоский выпуклый многоугольник, от которого отрезают лишнее. */
final class Slice {
	/** У грани и среза клетки не больше шести углов, и ещё по одному прибавляет каждый разрез. */
	private static final int MOST = 12;

	double[] at = new double[MOST * 3];
	int corners;
	private double[] spare = new double[MOST * 3];

	void clear() {
		corners = 0;
	}

	void add(double x, double y, double z) {
		int i = corners++ * 3;
		at[i] = x;
		at[i + 1] = y;
		at[i + 2] = z;
	}

	/** Оставляет только то, где {@code x·wayX + y·wayY + z·wayZ} не больше {@code most}. */
	void cut(double wayX, double wayY, double wayZ, double most) {
		double[] old = at;
		int count = corners;
		at = spare;
		spare = old;
		corners = 0;
		for (int i = 0; i < count; i++) {
			int one = i * 3, two = (i + 1) % count * 3;
			double here = old[one] * wayX + old[one + 1] * wayY + old[one + 2] * wayZ - most;
			double next = old[two] * wayX + old[two + 1] * wayY + old[two + 2] * wayZ - most;
			if (here <= 0) {
				add(old[one], old[one + 1], old[one + 2]);
			}
			if (here < 0 && next > 0 || here > 0 && next < 0) {
				double part = here / (here - next);
				add(old[one] + (old[two] - old[one]) * part, old[one + 1] + (old[two + 1] - old[one + 1]) * part, old[one + 2] + (old[two + 2] - old[one + 2]) * part);
			}
		}
	}

	/** Среднее углов по этой оси. */
	double middle(int axis) {
		double sum = 0;
		for (int i = 0; i < corners; i++) {
			sum += at[i * 3 + axis];
		}
		return sum / corners;
	}
}
