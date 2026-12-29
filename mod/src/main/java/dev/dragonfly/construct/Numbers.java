package dev.dragonfly.construct;

import net.minecraft.world.phys.Vec3;

/** Числа, которые назвал мод. Ошибку в его расчётах лучше показать ему сразу, чем отдать движку бесконечную силу. */
public final class Numbers {
	private Numbers() {
	}

	/** Движок считает во {@code float}: что туда не помещается, для него тоже бесконечность. */
	public static double finite(double value, String what) {
		if (Float.isFinite((float) value)) {
			return value;
		}
		throw new IllegalArgumentException("Не число: " + what + " " + value);
	}

	public static Vec3 finite(Vec3 value, String what) {
		if (Float.isFinite((float) value.x) && Float.isFinite((float) value.y) && Float.isFinite((float) value.z)) {
			return value;
		}
		throw new IllegalArgumentException("Не число: " + what + " " + value);
	}

	/** Не меньше нуля. Бесконечность — «без предела». */
	public static float most(double value, String what) {
		if (value >= 0) {
			return (float) Math.min(value, Float.MAX_VALUE);
		}
		throw new IllegalArgumentException("Не может быть меньше нуля: " + what + " " + value);
	}

	/** Между этими двумя. */
	public static double within(double value, double least, double most, String what) {
		if (value >= least && value <= most) {
			return value;
		}
		throw new IllegalArgumentException("Не бывает: " + what + " " + value + ", а можно от " + least + " до " + most);
	}

	/** Стрелка той же стороны, но длиной в один блок. */
	public static Vec3 unit(Vec3 way, String what) {
		double length = finite(way, what).length();
		if (length < 1e-6) {
			throw new IllegalArgumentException("Не сказано, в какую сторону: " + what + " " + way);
		}
		return way.scale(1 / length);
	}
}
