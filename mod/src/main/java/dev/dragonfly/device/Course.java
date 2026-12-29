package dev.dragonfly.device;

import dev.dragonfly.api.device.Helm;
import dev.dragonfly.construct.Numbers;
import dev.dragonfly.engine.protocol.Orders;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Чего хочет штурвал. {@link Double#NaN} — об этом не сказано, и движок оставит как есть.
 *
 * @param bow  нос
 * @param lean куда в мире смотреть верху корабля, единичный; {@code null} — куда угодно
 */
public record Course(Direction bow, double forward, double right, double up, double turn, double pitch, double roll, @Nullable Vec3 lean, double pace) implements Helm, Fitting {
	/** Быстрее не ведёт: блоков в секунду и градусов в секунду. */
	private static final double FASTEST = 1000, DIZZIEST = 3600;

	public static Course facing(Direction bow) {
		if (bow.getAxis().isVertical()) {
			throw new IllegalArgumentException("Нос корабля смотрит вбок, а не " + bow);
		}
		return new Course(bow, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, null, 5);
	}

	@Override
	public Course forward(double speed) {
		return new Course(bow, speed(speed), right, up, turn, pitch, roll, lean, pace);
	}

	@Override
	public Course right(double speed) {
		return new Course(bow, forward, speed(speed), up, turn, pitch, roll, lean, pace);
	}

	@Override
	public Course up(double speed) {
		return new Course(bow, forward, right, speed(speed), turn, pitch, roll, lean, pace);
	}

	@Override
	public Course turn(double degrees) {
		return new Course(bow, forward, right, up, rate(degrees), pitch, roll, lean, pace);
	}

	@Override
	public Course pitch(double degrees) {
		return new Course(bow, forward, right, up, turn, rate(degrees), roll, lean, pace);
	}

	@Override
	public Course roll(double degrees) {
		return new Course(bow, forward, right, up, turn, pitch, rate(degrees), lean, pace);
	}

	@Override
	public Course level() {
		return lean(new Vec3(0, 1, 0));
	}

	@Override
	public Course lean(Vec3 up) {
		return new Course(bow, forward, right, this.up, turn, pitch, roll, Numbers.unit(up, "верх корабля"), pace);
	}

	@Override
	public Course pace(double acceleration) {
		return new Course(bow, forward, right, up, turn, pitch, roll, lean, Numbers.within(acceleration, 0, 1e6, "разгон"));
	}

	private static double speed(double value) {
		return Numbers.within(value, -FASTEST, FASTEST, "скорость");
	}

	private static double rate(double value) {
		return Numbers.within(value, -DIZZIEST, DIZZIEST, "вращение");
	}

	@Override
	public boolean idle() {
		return false;
	}

	@Override
	public void fit(Orders orders, long body, Vec3i cell, int slot, double gravity) {
		// у движка скорости — по осям корабля, а у штурвала — от носа. Вправо вокруг вертикали — это против счёта углов
		float[] way = {0, (float) up, 0}, spin = {0, (float) -Math.toRadians(turn), 0};
		Direction side = bow.getClockWise();
		int ahead = bow.getAxis().ordinal(), aside = side.getAxis().ordinal();
		way[ahead] = (float) (forward * bow.getAxisDirection().getStep());
		way[aside] = (float) (right * side.getAxisDirection().getStep());
		spin[ahead] = (float) (Math.toRadians(roll) * bow.getAxisDirection().getStep());
		spin[aside] = (float) (Math.toRadians(pitch) * side.getAxisDirection().getStep());
		int given = lean == null ? 0 : 1 << 6;
		for (int i = 0; i < 3; i++) {
			given |= said(way, i) << i | said(spin, i) << i + 3;
		}
		Vec3 top = lean == null ? Vec3.ZERO : lean;
		orders.helm(body, cell.getX(), cell.getY(), cell.getZ(), slot, given, way[0], way[1], way[2], spin[0], spin[1], spin[2], (float) top.x, (float) top.y, (float) top.z, (float) pace);
	}

	/** Сказано ли это: 1 или 0. О чём не сказано, на том месте станет ноль: пустых чисел движок не читает. */
	private static int said(float[] numbers, int at) {
		if (Float.isNaN(numbers[at])) {
			numbers[at] = 0;
			return 0;
		}
		return 1;
	}
}
