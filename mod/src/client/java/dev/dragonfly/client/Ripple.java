package dev.dragonfly.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.dragonfly.construct.Wave;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/**
 * Волна, которая идёт по конструкции у игрока: блок на её пути подпрыгивает, садится и вздрагивает. Сами блоки двигает шейдер
 * ({@code wave.glsl}) по тем же формулам и числам, что здесь; этот класс — часы волны и то, что рисуется не вместе с блоками: сундуки,
 * таблички, рамки.
 */
public final class Ripple {
	/** Высота прыжка, блоков, и наибольший крен в нём, радиан: блок переваливается через волну, как лодка. */
	private static final double HEIGHT = 0.3, TILT = 0.16;
	/** Приземлившись, он приседает и отскакивает ровно раз; с такой скоростью эта дрожь затухает, 1/с. */
	private static final double SPRING = 2 * Math.PI / Wave.SETTLE, DAMP = 12;
	/** Гладкая рябь, которой идут далёкие секции, выше прыжка одного блока во столько раз. */
	private static final double SWAY = 0.5;
	/** Меньше единицы — волна у сердца не спешит, а к краям разгоняется. */
	private static final double EASE = 0.75;
	/** Дольше этого картинку не ждёт, тиков: корабль вот-вот поедет. */
	private static final int PATIENCE = 5;

	public final Wave wave;
	/** Откуда она расходится, от нуля конструкции. */
	public final Vec3 heart;
	private final Chime chime;
	/** Сколько тиков она уже шла, когда о ней узнали. */
	private final double age;
	/** С какого мига она ждёт свою картинку. */
	private double heard;
	/** Когда пошли её часы; до тех пор все блоки на местах. */
	private double started = Double.NaN;

	/** @param now сколько тиков прошло у {@link ClientConstructs#now()} */
	Ripple(ClientConstruct construct, Wave wave, double age, double now) {
		this.wave = wave;
		this.age = age;
		heard = now;
		heart = Vec3.atCenterOf(wave.heart().subtract(construct.zero));
		chime = new Chime(construct, this);
	}

	/** Те же числа — шейдеру. */
	public static Map<String, Double> numbers() {
		return Map.of("DRAGONFLY_HOP", Wave.HOP, "DRAGONFLY_SETTLE", Wave.SETTLE, "DRAGONFLY_JITTER", Wave.JITTER, "DRAGONFLY_HEIGHT", HEIGHT,
				"DRAGONFLY_TILT", TILT, "DRAGONFLY_SPRING", SPRING, "DRAGONFLY_DAMP", DAMP, "DRAGONFLY_EASE", EASE, "DRAGONFLY_SWAY", SWAY);
	}

	// часы

	/** Корабля ещё не видно, и терпение у неё пока не кончается. */
	public void postpone(double now) {
		heard = now;
	}

	/** Картинка к ней готова — или ждать больше нельзя. */
	public void begin(boolean ready, double now) {
		if (Double.isNaN(started) && (ready || now - heard >= PATIENCE)) {
			started = now - age;
		}
	}

	/** Сколько секунд она идёт по своим часам. */
	public double time(double now) {
		return Double.isNaN(started) ? 0 : (now - started) / 20 * wave.pace();
	}

	boolean over(double now) {
		return time(now) >= wave.length();
	}

	void tick(double now) {
		begin(false, now);
		chime.play(time(now));
	}

	// блоки

	/** Через сколько секунд она дойдёт до этой точки. */
	private double delay(Vec3 at) {
		double far = Math.min(heart.distanceTo(at) / wave.reach(), 1);
		return wave.spread() * Math.pow(wave.landing() ? 1 - far : far, EASE);
	}

	/** Через сколько секунд за ней пойдёт блок этой клетки, считая от нуля конструкции. */
	double delay(int x, int y, int z, int way) {
		// столб неполных блоков прыгает целиком, поэтому высота ему жребия не меняет
		int lot = x * 73856093 ^ (way == Direction.UP.ordinal() ? 0 : y) * 19349663 ^ z * 83492791;
		lot = (lot ^ lot >>> 13) * 1274126177;
		return delay(new Vec3(x + 0.5, y + 0.5, z + 0.5)) + Wave.JITTER / 255 * (lot >>> 24);
	}

	/** На сколько блоков он сошёл с места через столько секунд после того, как она до него дошла; меньше нуля — присел. */
	static double hop(double since) {
		if (since <= 0 || since >= Wave.HOP + Wave.SETTLE) {
			return 0;
		}
		double part = since / Wave.HOP, after = since - Wave.HOP;
		return part < 1 ? 4 * HEIGHT * part * (1 - part) : -4 * HEIGHT / (Wave.HOP * SPRING) * Math.sin(SPRING * after) * Math.exp(-DAMP * after);
	}

	/** Дальше рисуют там, куда эту клетку отнесла гладкая рябь: она уносит всё от своего сердца. */
	public void sway(PoseStack poses, BlockPos cell, double now) {
		Vec3 middle = Vec3.atCenterOf(cell), away = middle.subtract(heart);
		double much = SWAY * hop(time(now) - delay(middle)) / Math.max(away.length(), 1);
		poses.translate(away.x * much, away.y * much, away.z * much);
	}

	/**
	 * Дальше рисуют там, где волна сейчас держит эту клетку.
	 *
	 * @param poses начало осей — нижний угол клетки
	 * @param from  блок, за которым она движется, от нуля конструкции; {@code way} — куда он прыгает
	 */
	public void move(PoseStack poses, BlockPos cell, BlockPos from, int way, double now) {
		double since = time(now) - delay(from.getX(), from.getY(), from.getZ(), way);
		if (way >= Direction.values().length || since <= 0 || since >= Wave.HOP + Wave.SETTLE) {
			return;
		}
		Vec3 up = Direction.values()[way].getUnitVec3(), middle = Vec3.atCenterOf(from.subtract(cell));
		double hop = hop(since), high = up.dot(new Vec3(0.5, 0.5, 0.5).subtract(middle));
		if (hop < 0) {
			hop *= Math.clamp(high + 0.5, 0, 1);
		}
		poses.translate(up.x * hop, up.y * hop, up.z * hop);
		if (since < Wave.HOP) {
			Vec3 away = Vec3.atCenterOf(from).subtract(heart).scale(wave.landing() ? -1 : 1);
			Vector3f axis = up.cross(away).toVector3f();
			if (axis.length() > 0.01) {
				poses.translate(middle.x, middle.y, middle.z);
				poses.mulPose(Axis.of(axis.normalize()).rotation((float) (TILT * Math.sin(2 * Math.PI * since / Wave.HOP) / Math.max(high, 1))));
				poses.translate(-middle.x, -middle.y, -middle.z);
			}
		}
	}
}
