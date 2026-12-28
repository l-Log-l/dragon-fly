package dev.dragonfly.construct;

import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.engine.protocol.Pose;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Моторы движка, которые ведут конструкцию за центр масс. Силы у них не больше, чем велено, поэтому сквозь стены они никого не тащат и
 * везут тех, кто на ней стоит.
 */
final class Tow {
	private static final int ONE = 1 << 30, FREE = 0b111111;
	/** Сдвинулся центр масс дальше этого — его берут заново, блоков. */
	private static final double SHIFTED = 1 / 16.0;

	private final ServerConstructs constructs;
	final ServerConstruct construct;
	private final long joint;
	/** За что держат сейчас; {@code null} — в движке моторов ещё нет. */
	private @Nullable Vec3 center;

	Tow(ServerConstructs constructs, ServerConstruct construct, long joint) {
		this.constructs = constructs;
		this.construct = construct;
		this.joint = joint;
	}

	/** Держат ли её уже. */
	boolean holds() {
		return center != null;
	}

	/**
	 * На этот тик.
	 *
	 * @param velocity скорость центра масс, блоков в секунду
	 * @param spin     угловая, радиан в секунду, в осях мира
	 * @param strength какое ускорение силам по плечу, блоков/с²; тяготение — в том же счёте
	 */
	void pull(Vec3 velocity, Vec3 spin, double strength) {
		Orders orders = constructs.orders();
		Vec3 now = construct.center();
		if (center != null && center.distanceTo(now) > SHIFTED) {
			loosen();
		}
		if (center == null) {
			center = now;
			Vec3 at = construct.frame().out(now.x, now.y, now.z);
			orders.joint(joint, 0, Pose.fixed(at.x), Pose.fixed(at.y), Pose.fixed(at.z), 0, 0, 0, ONE,
					construct.id, Pose.fixed(now.x), Pose.fixed(now.y), Pose.fixed(now.z), 0, 0, 0, ONE, FREE, true, 0);
		}
		float force = (float) (construct.weight() * strength);
		// момент, который разгонит её край так же, как сила — середину
		float torque = (float) (force * construct.size() / 6);
		orders.motor(joint, 0, (float) velocity.x, force);
		orders.motor(joint, 1, (float) velocity.y, force);
		orders.motor(joint, 2, (float) velocity.z, force);
		orders.motor(joint, 3, (float) spin.x, torque);
		orders.motor(joint, 4, (float) spin.y, torque);
		orders.motor(joint, 5, (float) spin.z, torque);
	}

	/** Движок сменился и моторов не помнит. */
	void lost() {
		center = null;
	}

	private void loosen() {
		if (center != null) {
			center = null;
			constructs.orders().detach(joint);
		}
	}

	/** Отпускает её: дальше она сама по себе. */
	void release() {
		loosen();
		constructs.untied(joint);
	}
}
