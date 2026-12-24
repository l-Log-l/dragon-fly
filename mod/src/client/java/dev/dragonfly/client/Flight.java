package dev.dragonfly.client;

import dev.dragonfly.construct.Frame;
import net.minecraft.world.phys.Vec3;

/**
 * Как конструкция двигалась, судя по последней вести, — и где она окажется, если следующая опоздает.
 *
 * @param velocity скорость центра масс, блоков в секунду
 * @param spin вращение, радиан в секунду, в осях мира
 * @param center где центр масс, от нуля конструкции
 * @param slows какую долю скорости она потеряла за последний шаг
 * @param calms то же о вращении
 */
record Flight(Vec3 velocity, Vec3 spin, Vec3 center, double slows, double calms) {
	static final Flight NONE = new Flight(Vec3.ZERO, Vec3.ZERO, Vec3.ZERO, 0, 0);
	/** Шагов сервера в секунде. */
	private static final double STEPS = 20;

	/** @param steps сколько шагов прошло с прошлой вести о ней */
	Flight next(Vec3 velocity, Vec3 spin, Vec3 center, int steps) {
		return new Flight(velocity, spin, center, steps == 1 ? lost(this.velocity, velocity) : 0, steps == 1 ? lost(this.spin, spin) : 0);
	}

	/** Она остановилась. */
	Flight still() {
		return new Flight(Vec3.ZERO, Vec3.ZERO, center, 0, 0);
	}

	boolean rests() {
		return velocity.equals(Vec3.ZERO) && spin.equals(Vec3.ZERO);
	}

	/** Поза через {@code steps} шагов после {@code last}. Кто тормозил, тормозит и дальше, пока не встанет: при крушении иначе промахнуться на блоки. */
	Frame after(Frame last, double steps, Vec3 pivot) {
		return last.onward(velocity.scale(path(slows, steps) / STEPS), spin.scale(path(calms, steps) / STEPS), pivot, 1);
	}

	private static double lost(Vec3 was, Vec3 now) {
		double left = now.lengthSqr();
		return left == 0 ? 0 : Math.max(was.subtract(now).dot(now) / left, 0);
	}

	/** Сколько шагов прежним ходом она прошла бы за {@code steps}, теряя за каждый долю {@code loss}. */
	private static double path(double loss, double steps) {
		double moves = Math.min(steps, 1 / loss);
		return moves - loss * moves * moves / 2;
	}
}
