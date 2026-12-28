package dev.dragonfly.construct;

import dev.dragonfly.api.physics.Body;
import dev.dragonfly.engine.protocol.BodyView;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.engine.protocol.Pose;
import java.util.function.Consumer;
import net.minecraft.world.phys.Vec3;

/** Конструкция глазами физики, какой её видят моды: переводит их меры и места в приказы движку. */
final class ServerBody implements Body {
	private final ServerConstruct construct;

	ServerBody(ServerConstruct construct) {
		this.construct = construct;
	}

	private ServerConstructs constructs() {
		return ServerConstructs.of(construct.level());
	}

	@Override
	public double mass() {
		construct.weigh();
		return construct.weight();
	}

	@Override
	public Vec3 center() {
		construct.weigh();
		Vec3 center = construct.center();
		return construct.frame().out(center.x, center.y, center.z);
	}

	@Override
	public Vec3 velocity() {
		return construct.velocity();
	}

	@Override
	public Vec3 spin() {
		return construct.spin().scale(180 / Math.PI);
	}

	// силы

	/**
	 * Приказ, который что-то сдвинет. Закреплённую ничто не сдвинет, а пока время остановлено, силе не на что подействовать: иначе они
	 * копились бы, и с первым же шагом всё накопленное сработало бы разом.
	 */
	private void move(Consumer<Orders> how) {
		if (!construct.pinned && construct.level().tickRateManager().runsNormally()) {
			construct.order(constructs().orders(), how);
		}
	}

	/** Место, как бы его ни назвали, — в мире. */
	private Vec3 place(Vec3 at) {
		return finite(Constructs.toWorld(construct.level(), at), "место");
	}

	@Override
	public void applyForce(Vec3 force) {
		applyForce(force, center());
	}

	@Override
	public void applyForce(Vec3 force, Vec3 at) {
		Vec3 pull = finite(force, "сила"), point = place(at);
		move(orders -> orders.push(construct.id, (float) pull.x, (float) pull.y, (float) pull.z, Pose.fixed(point.x), Pose.fixed(point.y), Pose.fixed(point.z)));
	}

	@Override
	public void applyTorque(Vec3 torque) {
		Vec3 twist = finite(torque, "момент");
		move(orders -> orders.twist(construct.id, (float) twist.x, (float) twist.y, (float) twist.z));
	}

	@Override
	public void applyImpulse(Vec3 impulse) {
		applyImpulse(impulse, center());
	}

	@Override
	public void applyImpulse(Vec3 impulse, Vec3 at) {
		Vec3 kick = finite(impulse, "импульс"), point = place(at);
		move(orders -> orders.strike(construct.id, (float) kick.x, (float) kick.y, (float) kick.z, Pose.fixed(point.x), Pose.fixed(point.y), Pose.fixed(point.z)));
	}

	// скорости: каждая — сама по себе, а то, что ей в этом же тике уже дали толчки, остаётся при ней

	@Override
	public void setVelocity(Vec3 velocity) {
		finite(velocity, "скорость");
		BodyView now = construct.view();
		speed(velocity, now == null ? construct.spin() : new Vec3(now.spinX, now.spinY, now.spinZ));
	}

	@Override
	public void setSpin(Vec3 spin) {
		Vec3 turn = finite(spin, "вращение").scale(Math.PI / 180);
		BodyView now = construct.view();
		speed(now == null ? construct.velocity() : new Vec3(now.velocityX, now.velocityY, now.velocityZ), turn);
	}

	private void speed(Vec3 velocity, Vec3 spin) {
		if (construct.exists() && !construct.pinned) {
			construct.motion(velocity, spin);
			constructs().motion(construct, velocity, spin);
		}
	}

	@Override
	public double gravity() {
		return construct.gravity();
	}

	@Override
	public void setGravity(double share) {
		if (!Float.isFinite((float) share)) {
			throw new IllegalArgumentException("Доля тяготения — не число: " + share);
		}
		construct.gravity(constructs().orders(), (float) share);
	}

	@Override
	public void setPinned(boolean pinned) {
		if (construct.exists()) {
			constructs().pin(construct, pinned);
		}
	}

	/** Ошибку в расчётах мода лучше показать ему сразу, чем принять от него бесконечную силу. */
	private static Vec3 finite(Vec3 value, String what) {
		if (Float.isFinite((float) value.x) && Float.isFinite((float) value.y) && Float.isFinite((float) value.z)) {
			return value;
		}
		throw new IllegalArgumentException("Не число: " + what + " " + value);
	}
}
