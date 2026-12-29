package dev.dragonfly.device;

import dev.dragonfly.api.device.Gyro;
import dev.dragonfly.construct.Numbers;
import dev.dragonfly.engine.protocol.Orders;
import net.minecraft.core.Vec3i;

/**
 * Гироскоп.
 *
 * @param most самый большой момент, Н·м
 * @param deck без штурвала — держать палубу ровно
 * @param stop без штурвала — гасить всякое вращение
 */
public record Flywheel(double most, boolean deck, boolean stop) implements Gyro, Fitting {
	public static Flywheel of(double most) {
		return new Flywheel(Numbers.within(most, 0, Thruster.STRONGEST, "момент"), false, false);
	}

	@Override
	public Flywheel level() {
		return new Flywheel(most, true, stop);
	}

	@Override
	public Flywheel still() {
		return new Flywheel(most, deck, true);
	}

	@Override
	public boolean idle() {
		return most == 0;
	}

	@Override
	public void fit(Orders orders, long body, Vec3i cell, int slot, double gravity) {
		orders.gyro(body, cell.getX(), cell.getY(), cell.getZ(), slot, (float) most, deck, stop);
	}
}
