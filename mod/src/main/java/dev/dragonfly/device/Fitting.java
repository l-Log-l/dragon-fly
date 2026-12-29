package dev.dragonfly.device;

import dev.dragonfly.api.device.Device;
import dev.dragonfly.construct.Numbers;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.engine.protocol.Pose;
import net.minecraft.core.Vec3i;
import net.minecraft.world.phys.Vec3;

/** Устройство, которое движок ставит на блок. */
public sealed interface Fitting extends Device permits Thruster, Plate, Flywheel, Course, Load, Tread {
	/** Место, о котором ничего не сказали. */
	Vec3 MIDDLE = new Vec3(0.5, 0.5, 0.5);

	/**
	 * Приказывает движку поставить его.
	 *
	 * @param cell    клетка блока, от нуля тела
	 * @param slot    которое оно у своего блока
	 * @param gravity тяготение, блоков/с²
	 */
	void fit(Orders orders, long body, Vec3i cell, int slot, double gravity);

	/** Ничего ли оно сейчас не делает: такое движку незачем и считать. */
	boolean idle();

	/** Названа ли его сила весом: тогда от тяготения зависит и она. */
	default boolean weighs() {
		return false;
	}

	/** Всё ли в нём сказано. */
	default void check() {
	}

	/** Место на блоке — от нуля тела, как его записывает движок. */
	static long point(int cell, double at) {
		return Pose.fixed(cell + at);
	}

	/** Место, которое назвал мод: оно может быть и вне блока, но не за краем двора. */
	static Vec3 at(double x, double y, double z) {
		double far = 2048;
		return new Vec3(Numbers.within(x, -far, far, "место"), Numbers.within(y, -far, far, "место"), Numbers.within(z, -far, far, "место"));
	}
}
