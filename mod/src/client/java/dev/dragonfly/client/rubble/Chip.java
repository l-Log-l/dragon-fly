package dev.dragonfly.client.rubble;

import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.rubble.Look.Shape;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;

/** Осколок: маленькая коробочка с кусочком той самой картинки. Кувыркаясь, летит, отскакивает и ложится плашмя. */
final class Chip extends Bit {
	/** За столько последних тиков он пропадает. */
	private static final int FADES = 12;
	private static final float PIXEL = 1 / 16f;

	final Crumb of;
	/** Угол его кусочка на картинке, от 0 до 1. */
	final float u, v;
	/** Полразмера, блоков. */
	float wide, high, deep;
	final Quaternionf turn = new Quaternionf(), old = new Quaternionf();
	/** Вокруг чего он кувыркается и на сколько радиан за тик. */
	private final float axisX, axisY, axisZ;
	private float spin;
	/** У каждого плоского своё место в качании. */
	final float phase;
	boolean rests;
	/** Палуба, на которую он лёг, и где на ней, во дворе. */
	@Nullable ClientConstruct deck;
	Vec3 spot = Vec3.ZERO;

	Chip(double x, double y, double z, double wayX, double wayY, double wayZ, Crumb of, RandomSource random) {
		super(x, y, z, wayX, wayY, wayZ, 55 + random.nextInt(70));
		this.of = of;
		Look look = of.look;
		// мелких всегда больше, чем крупных
		float size = Mth.lerp(random.nextFloat() * random.nextFloat(), look.small(), look.big()) * PIXEL / 2;
		wide = size;
		high = size * Mth.nextFloat(random, 0.55f, 1);
		deep = size * Mth.nextFloat(random, 0.55f, 1);
		if (look.shape() == Shape.SPLINTER) {
			high = Mth.nextFloat(random, 0.4f, 1.1f) * PIXEL;
			deep = Mth.nextFloat(random, 0.4f, 0.9f) * PIXEL;
		} else if (look.shape() == Shape.FLAKE || look.shape() == Shape.PLATE) {
			high = 0.12f * PIXEL;
		}
		float room = Math.max(1 - 2 * Math.max(wide, deep), 0), u = 0, v = 0;
		// у листвы и решёток картинка дырявая: кусочек берут там, где на ней что-то есть
		for (int i = 0; i < 6; i++) {
			u = random.nextFloat() * room;
			v = random.nextFloat() * room;
			if (of.solid(u + wide, v + deep)) {
				break;
			}
		}
		this.u = u;
		this.v = v;
		float yaw = random.nextFloat() * Mth.TWO_PI, lean = Mth.nextFloat(random, -0.7f, 0.7f), flat = Mth.sqrt(1 - lean * lean);
		axisX = Mth.cos(yaw) * flat;
		axisY = lean;
		axisZ = Mth.sin(yaw) * flat;
		spin = Mth.nextFloat(random, 0.15f, 0.8f) * (look.shape() == Shape.FLAKE ? 0.35f : 1);
		phase = random.nextFloat() * Mth.TWO_PI;
		turn.rotationAxis(random.nextFloat() * Mth.TWO_PI, axisX, axisY, axisZ);
		old.set(turn);
	}

	void tumble() {
		old.set(turn);
		if (!rests) {
			turn.rotateAxis(spin, axisX, axisY, axisZ).normalize();
			return;
		}
		// лёжа он доворачивается на ближайшую из своих граней, которой может лежать, — на широкую
		float x = 2 * (turn.x * turn.y - turn.w * turn.z), y = 1 - 2 * (turn.x * turn.x + turn.z * turn.z), z = 2 * (turn.y * turn.z + turn.w * turn.x), side = y < 0 ? -1 : 1;
		if (side * y < 0.9999f) {
			Quaternionf flat = new Quaternionf().rotationTo(x * side, y * side, z * side, 0, 1, 0).mul(turn);
			turn.slerp(flat, 0.45f).normalize();
		}
	}

	/** Ударился: крутится уже иначе. */
	void knock(float part) {
		spin *= -part;
	}

	/** Лёг. Капля при этом растекается. */
	void lie() {
		rests = true;
		wayX = wayY = wayZ = 0;
		if (of.look.shape() == Shape.BLOB) {
			wide *= 1.5f;
			deep *= 1.5f;
			high *= 0.3f;
		}
	}

	/** Какая его часть ещё не пропала. */
	float left(float part) {
		return Math.min((life - age - part) / FADES, 1);
	}
}
