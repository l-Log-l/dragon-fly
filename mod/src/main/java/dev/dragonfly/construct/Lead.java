package dev.dragonfly.construct;

import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniondc;
import org.jspecify.annotations.Nullable;

/**
 * Рука мода: ведёт точку корабля к цели, пока зовут каждый тик. Моторы те же, что у грави-пушки: скорость держит сам движок, внутри шага, поэтому рука не
 * раскачает корабль, даже если движок отстал на тик, — сила, посчитанная по старому месту, раскачала бы.
 */
final class Lead {
	/** Какую долю оставшегося пути проходить за секунду, быстрее чего не вести, блоков в секунду. */
	private static final double PACE = 10, MOST = 100;
	/** Цель за тик ушла дальше — это прыжок, а не ход, блоков. */
	private static final double LEAP = 5;

	private final Tow tow;
	private Vec3 goal = Vec3.ZERO;
	private long led = Long.MIN_VALUE / 2;

	Lead(Tow tow) {
		this.tow = tow;
	}

	void pull(Vec3 at, Vec3 to, @Nullable Quaterniondc turn, double push) {
		ServerConstruct ship = tow.construct;
		long now = ship.level().getGameTime();
		// цель и сама идёт: иначе корабль отставал бы от неё тем сильнее, чем она быстрее
		Vec3 step = to.subtract(goal), carried = now - led == 1 && step.length() < LEAP ? step.scale(20) : Vec3.ZERO;
		goal = to;
		led = now;
		Vec3 center = ship.center(), arm = at.subtract(ship.frame().out(center.x, center.y, center.z));
		Grasp grasp = new Grasp(PACE, push, MOST);
		Vec3 spin = turn == null ? Vec3.ZERO : grasp.round(arm.length() + ship.size() / 2).along(ship.frame().turnTo(turn));
		tow.pull(grasp.along(to.subtract(at)).add(carried).subtract(ship.spin().cross(arm)), spin, Math.abs(Physics.gravity(ship.level())) + push);
	}

	/** Позвали ли в этом тике или в прошлом. */
	boolean holds() {
		return tow.construct.level().getGameTime() - led <= 1;
	}

	void lost() {
		tow.lost();
	}

	void release() {
		tow.release();
	}
}
