package dev.dragonfly.device;

import dev.dragonfly.api.device.Wing;
import dev.dragonfly.construct.Numbers;
import dev.dragonfly.engine.protocol.Orders;
import net.minecraft.core.Vec3i;
import net.minecraft.world.phys.Vec3;

/**
 * Крыло, парус, руль.
 *
 * @param normal поперёк пластины, единичный
 * @param rudder на столько градусов её вправе повернуть штурвал
 */
public record Plate(Vec3 normal, Vec3 at, double area, double aspect, double rudder) implements Wing, Fitting {
	/** Дальше, радиан, руль не поворачивается. */
	private static final float FURTHEST = 0.6f;

	public static Plate across(Vec3 normal) {
		return new Plate(Numbers.unit(normal, "крыло"), MIDDLE, 1, 1, 0);
	}

	@Override
	public Plate area(double blocks) {
		return new Plate(normal, at, Numbers.within(blocks, 0, 1e6, "площадь"), aspect, rudder);
	}

	@Override
	public Plate aspect(double ratio) {
		return new Plate(normal, at, area, Numbers.within(ratio, 0.001, 1000, "удлинение"), rudder);
	}

	@Override
	public Plate at(double x, double y, double z) {
		return new Plate(normal, Fitting.at(x, y, z), area, aspect, rudder);
	}

	@Override
	public Plate rudder(double degrees) {
		return new Plate(normal, at, area, aspect, Numbers.most(degrees, "поворот руля"));
	}

	@Override
	public boolean idle() {
		return area == 0;
	}

	@Override
	public void fit(Orders orders, long body, Vec3i cell, int slot, double gravity) {
		orders.wing(body, cell.getX(), cell.getY(), cell.getZ(), slot, Fitting.point(cell.getX(), at.x), Fitting.point(cell.getY(), at.y), Fitting.point(cell.getZ(), at.z),
				(float) normal.x, (float) normal.y, (float) normal.z, (float) area, (float) aspect, Math.min((float) Math.toRadians(rudder), FURTHEST));
	}
}
