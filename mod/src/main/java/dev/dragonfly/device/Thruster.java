package dev.dragonfly.device;

import dev.dragonfly.api.device.Thrust;
import dev.dragonfly.construct.Numbers;
import dev.dragonfly.engine.protocol.Curve;
import dev.dragonfly.engine.protocol.Orders;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.Vec3i;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Тяга.
 *
 * @param way    куда толкает, а у маховика — вокруг чего вращает; единичный
 * @param points сила от скорости, по возрастанию скоростей
 * @param weighs сила — в килограммах, которые она удержит, а не в ньютонах
 * @param power  доля силы; {@link Double#NaN} — не сказано
 * @param least  от какой доли до какой вправе просить штурвал; {@link Double#NaN} — он ему не указ
 */
public record Thruster(Kind kind, Vec3 way, Vec3 at, double twist, List<Point> points, boolean weighs, In in, double power, double least, double most) implements Thrust, Fitting {
	/** Толкает, тянет к небу или только вращает. */
	public enum Kind {
		ALONG, UP, AROUND
	}

	/** За что держится; по порядку — номера движка. */
	public enum In {
		ANYTHING, AIR, WATER
	}

	/** Блоков в секунду, а у маховика — градусов. */
	public record Point(double speed, double force) {
	}

	/** Точек в кривой, не больше. */
	private static final int POINTS = 16;
	/** Быстрее никто не летает и не вращается: блоков в секунду и градусов в секунду. */
	private static final double FASTEST = 1000, DIZZIEST = 1e5;
	/** Ближе друг к другу точки кривой не стоят. */
	private static final double CLOSE = 0.01, NARROW = 0.1;
	/** Сильнее устройств не бывает, Н. */
	static final double STRONGEST = 1e12;

	private static Thruster of(Kind kind, Vec3 way) {
		return new Thruster(kind, way, MIDDLE, 0, List.of(), false, In.ANYTHING, Double.NaN, Double.NaN, Double.NaN);
	}

	public static Thruster along(Vec3 way) {
		return of(Kind.ALONG, Numbers.unit(way, "тяга"));
	}

	public static Thruster up() {
		return of(Kind.UP, new Vec3(0, 1, 0));
	}

	public static Thruster around(Vec3 axis) {
		return of(Kind.AROUND, Numbers.unit(axis, "ось"));
	}

	@Override
	public Thruster newtons(double force) {
		return point(0, force, false);
	}

	@Override
	public Thruster newtons(double speed, double force) {
		return point(speed, force, false);
	}

	@Override
	public Thruster kilograms(double mass) {
		return point(0, mass, true);
	}

	@Override
	public Thruster fades(double speed) {
		return point(speed, 0, weighs);
	}

	private Thruster point(double speed, double force, boolean weighs) {
		boolean spins = kind == Kind.AROUND;
		double fastest = spins ? DIZZIEST : FASTEST, close = spins ? NARROW : CLOSE;
		Point point = new Point(Numbers.within(speed, -fastest, fastest, "скорость"), Numbers.within(force, -STRONGEST, STRONGEST, "сила"));
		List<Point> next = new ArrayList<>(points);
		next.removeIf(one -> Math.abs(one.speed - speed) < close);
		if (weighs != this.weighs && next.stream().anyMatch(one -> one.force != 0)) {
			throw new IllegalStateException("Сила — или в ньютонах, или в килограммах, но не так и эдак сразу");
		}
		next.add(point);
		if (next.size() > POINTS) {
			throw new IllegalArgumentException("Точек у силы больше " + POINTS);
		}
		next.sort(Comparator.comparingDouble(Point::speed));
		return new Thruster(kind, way, at, twist, List.copyOf(next), weighs, in, power, least, most);
	}

	@Override
	public Thruster at(double x, double y, double z) {
		return new Thruster(kind, way, Fitting.at(x, y, z), twist, points, weighs, in, power, least, most);
	}

	@Override
	public Thruster twist(double metres) {
		if (kind == Kind.AROUND) {
			throw new IllegalStateException("Маховик и так только вращает: сколько, говорит его сила");
		}
		return new Thruster(kind, way, at, Numbers.within(metres, -1000, 1000, "закрутка"), points, weighs, in, power, least, most);
	}

	@Override
	public Thruster inAir() {
		return in(In.AIR);
	}

	@Override
	public Thruster inWater() {
		return in(In.WATER);
	}

	private Thruster in(In in) {
		return new Thruster(kind, way, at, twist, points, weighs, in, power, least, most);
	}

	@Override
	public Thruster power(double share) {
		return new Thruster(kind, way, at, twist, points, weighs, in, share(share), least, most);
	}

	@Override
	public Thruster steered() {
		return steered(0, 1);
	}

	@Override
	public Thruster steered(double least, double most) {
		if (least > most) {
			throw new IllegalArgumentException("Доли наоборот: от " + least + " до " + most);
		}
		return new Thruster(kind, way, at, twist, points, weighs, in, power, share(least), share(most));
	}

	private static double share(double value) {
		return Mth.clamp(Numbers.finite(value, "доля силы"), -1, 1);
	}

	private boolean obeys() {
		return !Double.isNaN(least);
	}

	/** Сколько тянет сам, без штурвала. */
	private double own() {
		return !Double.isNaN(power) ? power : obeys() ? 0 : 1;
	}

	@Override
	public void check() {
		if (points.isEmpty()) {
			throw new IllegalStateException("У тяги не названа сила: newtons() или kilograms()");
		}
	}

	@Override
	public boolean idle() {
		return own() == 0 && !(obeys() && (least != 0 || most != 0)) || points.stream().allMatch(point -> point.force == 0);
	}

	@Override
	public void fit(Orders orders, long body, Vec3i cell, int slot, double gravity) {
		boolean spins = kind == Kind.AROUND;
		float[] curve = new float[points.size() * 2];
		for (int i = 0; i < points.size(); i++) {
			Point point = points.get(i);
			curve[2 * i] = (float) (spins ? Math.toRadians(point.speed) : point.speed);
			curve[2 * i + 1] = (float) Mth.clamp(weighs ? point.force * gravity : point.force, -STRONGEST, STRONGEST);
		}
		Vec3 push = spins ? Vec3.ZERO : way, spin = spins ? way : way.scale(twist);
		orders.thrust(body, cell.getX(), cell.getY(), cell.getZ(), slot, Fitting.point(cell.getX(), at.x), Fitting.point(cell.getY(), at.y), Fitting.point(cell.getZ(), at.z),
				(float) push.x, (float) push.y, (float) push.z, (float) spin.x, (float) spin.y, (float) spin.z, kind == Kind.UP, in.ordinal(), new Curve(curve),
				(float) own(), obeys(), obeys() ? (float) least : 0, obeys() ? (float) most : 0);
	}
}
