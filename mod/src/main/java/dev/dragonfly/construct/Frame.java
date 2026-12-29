package dev.dragonfly.construct;

import dev.dragonfly.engine.protocol.Pose;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;

/** Место и поворот конструкции в блоках: переводит точки между ней и миром. */
public final class Frame {
	public static final Frame ZERO = new Frame(0, 0, 0, new Quaterniond());
	private static final double HALF = Math.sqrt(0.5);

	/** Где в мире её нуль. */
	public final double x, y, z;
	private final Quaterniond turn;
	private final Matrix3d matrix = new Matrix3d();

	public Frame(double x, double y, double z, Quaterniondc turn) {
		this.x = x;
		this.y = y;
		this.z = z;
		this.turn = new Quaterniond(turn);
		matrix.set(turn);
	}

	/** Без поворота. */
	public static Frame at(double x, double y, double z) {
		return new Frame(x, y, z, new Quaterniond());
	}

	public static Frame of(Pose pose) {
		Quaterniond turn = new Quaterniond(Pose.unit(pose.turnX()), Pose.unit(pose.turnY()), Pose.unit(pose.turnZ()), Pose.unit(pose.turnW()));
		return new Frame(Pose.blocks(pose.x()), Pose.blocks(pose.y()), Pose.blocks(pose.z()), turn.normalize());
	}

	/** Та же ли это поза, до последнего знака. */
	public boolean same(Frame other) {
		return x == other.x && y == other.y && z == other.z && turn.equals(other.turn);
	}

	public Pose pose() {
		return Pose.of(x, y, z, turn);
	}

	public Quaterniondc turn() {
		return turn;
	}

	public Vec3 out(double lx, double ly, double lz) {
		Matrix3d m = matrix;
		return new Vec3(x + m.m00 * lx + m.m10 * ly + m.m20 * lz, y + m.m01 * lx + m.m11 * ly + m.m21 * lz, z + m.m02 * lx + m.m12 * ly + m.m22 * lz);
	}

	public Vec3 in(double wx, double wy, double wz) {
		Matrix3d m = matrix;
		double dx = wx - x, dy = wy - y, dz = wz - z;
		return new Vec3(m.m00 * dx + m.m01 * dy + m.m02 * dz, m.m10 * dx + m.m11 * dy + m.m12 * dz, m.m20 * dx + m.m21 * dy + m.m22 * dz);
	}

	/** Поза того, кто стоит на этой конструкции и чья поза на ней — {@code inner}. */
	public Frame within(Frame inner) {
		Vec3 at = out(inner.x, inner.y, inner.z);
		return new Frame(at.x, at.y, at.z, turn.mul(inner.turn, new Quaterniond()));
	}

	/** Направление конструкции — в мире. */
	public Vec3 turnOut(Vec3 way) {
		Matrix3d m = matrix;
		return new Vec3(m.m00 * way.x + m.m10 * way.y + m.m20 * way.z, m.m01 * way.x + m.m11 * way.y + m.m21 * way.z, m.m02 * way.x + m.m12 * way.y + m.m22 * way.z);
	}

	/** Насколько ровно она стоит: косинус крена. Лежит на боку — ноль, вверх дном — минус единица. */
	public double upright() {
		return matrix.m11;
	}

	/** Направление мира — в осях конструкции. */
	public Vec3 turnIn(Vec3 way) {
		Matrix3d m = matrix;
		return new Vec3(m.m00 * way.x + m.m01 * way.y + m.m02 * way.z, m.m10 * way.x + m.m11 * way.y + m.m12 * way.z, m.m20 * way.x + m.m21 * way.y + m.m22 * way.z);
	}

	/** Прямая коробка мира вокруг коробки конструкции. */
	public AABB out(AABB box) {
		return around(box, out(center(box.minX, box.maxX), center(box.minY, box.maxY), center(box.minZ, box.maxZ)), true);
	}

	/** Прямая коробка в осях конструкции вокруг коробки мира. */
	public AABB in(AABB box) {
		return around(box, in(center(box.minX, box.maxX), center(box.minY, box.maxY), center(box.minZ, box.maxZ)), false);
	}

	/** Дальше этого ни одна точка коробки между двумя позами не сдвинулась. */
	public double apart(Frame other, AABB box) {
		if (this == other) {
			return 0;
		}
		double middleX = center(box.minX, box.maxX), middleY = center(box.minY, box.maxY), middleZ = center(box.minZ, box.maxZ);
		Vec3 alongX = new Vec3(box.getXsize() / 2, 0, 0), alongY = new Vec3(0, box.getYsize() / 2, 0), alongZ = new Vec3(0, 0, box.getZsize() / 2);
		return out(middleX, middleY, middleZ).distanceTo(other.out(middleX, middleY, middleZ))
				+ turnOut(alongX).distanceTo(other.turnOut(alongX)) + turnOut(alongY).distanceTo(other.turnOut(alongY)) + turnOut(alongZ).distanceTo(other.turnOut(alongZ));
	}

	private static double center(double low, double high) {
		return (low + high) / 2;
	}

	private AABB around(AABB box, Vec3 middle, boolean out) {
		Matrix3d m = matrix;
		double hx = box.getXsize() / 2, hy = box.getYsize() / 2, hz = box.getZsize() / 2;
		double ex = Math.abs(m.m00) * hx + Math.abs(out ? m.m10 : m.m01) * hy + Math.abs(out ? m.m20 : m.m02) * hz;
		double ey = Math.abs(out ? m.m01 : m.m10) * hx + Math.abs(m.m11) * hy + Math.abs(out ? m.m21 : m.m12) * hz;
		double ez = Math.abs(out ? m.m02 : m.m20) * hx + Math.abs(out ? m.m12 : m.m21) * hy + Math.abs(m.m22) * hz;
		return new AABB(middle.x - ex, middle.y - ey, middle.z - ez, middle.x + ex, middle.y + ey, middle.z + ez);
	}

	/**
	 * На сколько градусов компаса поворачивается то, что стоит на конструкции, пока она переходит из этой позы в другую.
	 *
	 * <p>Считается по самим позам, а не по пути между ними: иначе корабль, покачавшись на волнах, вернулся бы на место, а взгляд
	 * тех, кто на нём, — нет (при крене в 14° круг качки уводил бы его на 11°).
	 */
	public float yawTo(Frame next) {
		if (this == next) {
			return 0;
		}
		// поворот вокруг вертикали отсчитывается от того бока, который сейчас сверху: у перевёрнутой палубы компас тоже есть
		double ux = matrix.m01, uy = matrix.m11, uz = matrix.m21;
		double bx = 0, bz = 0, bw = 1;
		if (uy < -Math.max(Math.abs(ux), Math.abs(uz))) {
			bx = 1;
			bw = 0;
		} else if (Math.abs(ux) > Math.max(Math.abs(uy), Math.abs(uz))) {
			bz = -Math.copySign(HALF, ux);
			bw = HALF;
		} else if (Math.abs(uz) > Math.abs(uy)) {
			bx = Math.copySign(HALF, uz);
			bw = HALF;
		}
		return Mth.wrapDegrees((float) Math.toDegrees(compass(turn, bx, bz, bw) - compass(next.turn, bx, bz, bw)));
	}

	/** Поворот вокруг вертикали, радиан, после того как бок (bx, 0, bz, bw) встал вверх. */
	private static double compass(Quaterniondc q, double bx, double bz, double bw) {
		return 2 * Math.atan2(q.y() * bw + q.z() * bx - q.x() * bz, q.w() * bw - q.x() * bx - q.z() * bz);
	}

	/** Вокруг чего и на сколько радиан повернуться, чтобы стоять так же, — в осях мира. */
	public Vec3 turnTo(Quaterniondc next) {
		Quaterniond by = next.mul(turn.conjugate(new Quaterniond()), new Quaterniond());
		Vec3 axis = new Vec3(by.x, by.y, by.z);
		double half = axis.length();
		return half < 1e-9 ? Vec3.ZERO : axis.scale(2 * Math.atan2(half, Math.abs(by.w)) / half * (by.w < 0 ? -1 : 1));
	}

	/** Где она окажется через {@code time} секунд, если скорости не сменятся. {@code center} — центр масс, вокруг него она и вертится. */
	public Frame onward(Vec3 velocity, Vec3 spin, Vec3 center, double time) {
		double rate = spin.length();
		Quaterniond next = rate == 0 ? turn : new Quaterniond().rotationAxis(rate * time, spin.x / rate, spin.y / rate, spin.z / rate).mul(turn);
		return about(center, out(center.x, center.y, center.z).add(velocity.scale(time)), next);
	}

	/** Поза, в которой точка конструкции {@code pivot} стоит здесь. */
	private static Frame about(Vec3 pivot, Vec3 at, Quaterniond turn) {
		Vec3 arm = new Frame(0, 0, 0, turn).out(pivot.x, pivot.y, pivot.z);
		return new Frame(at.x - arm.x, at.y - arm.y, at.z - arm.z, turn);
	}

	/**
	 * Поза между двумя: поворот — по кратчайшей дуге, а по прямой едет {@code pivot}, точка конструкции. Ей быть у центра масс:
	 * остальные точки вращаются вокруг него, и прямая между двумя их местами прошла бы сквозь дугу.
	 */
	public Frame toward(Frame next, double part, Vec3 pivot) {
		if (part <= 0 || this == next) {
			return this;
		}
		if (part >= 1) {
			return next;
		}
		return about(pivot, out(pivot.x, pivot.y, pivot.z).lerp(next.out(pivot.x, pivot.y, pivot.z), part), turn.slerp(next.turn, part, new Quaterniond()));
	}
}
