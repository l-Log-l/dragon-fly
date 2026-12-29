package dev.dragonfly.device;

import dev.dragonfly.api.device.Surface;
import dev.dragonfly.construct.Numbers;
import dev.dragonfly.engine.protocol.Orders;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.world.phys.Vec3;

/**
 * Бегущая поверхность.
 *
 * @param slide скорость всех граней разом, блоков/с
 * @param turn  лента вокруг блока: у грани, что смотрит вдоль {@code n}, скорость {@code turn × n}
 * @param rub   своё трение; меньше нуля — как у материала
 */
public record Tread(Vec3 slide, Vec3 turn, double rub) implements Surface, Fitting {
	private static final double FASTEST = 1000;

	public static Tread belt(Direction forward, double speed) {
		if (forward.getAxis().isVertical()) {
			throw new IllegalArgumentException("Верх ленты едет вбок, а не " + forward + ": для такой есть around");
		}
		return around(new Vec3(0, 1, 0).cross(forward.getUnitVec3()), speed);
	}

	public static Tread around(Vec3 axis, double speed) {
		return new Tread(Vec3.ZERO, axis.scale(Numbers.within(speed, -FASTEST, FASTEST, "скорость ленты")), -1);
	}

	public static Tread sliding(Vec3 speed) {
		Numbers.within(Numbers.finite(speed, "скорость ленты").length(), 0, FASTEST, "скорость ленты");
		return new Tread(speed, Vec3.ZERO, -1);
	}

	@Override
	public Tread friction(double friction) {
		return new Tread(slide, turn, Numbers.within(friction, 0, 100, "трение"));
	}

	@Override
	public boolean idle() {
		return rub < 0 && slide.equals(Vec3.ZERO) && turn.lengthSqr() == 0;
	}

	@Override
	public void fit(Orders orders, long body, Vec3i cell, int slot, double gravity) {
		orders.belt(body, cell.getX(), cell.getY(), cell.getZ(), slot, (float) slide.x, (float) slide.y, (float) slide.z, (float) turn.x, (float) turn.y, (float) turn.z, (float) rub);
	}
}
