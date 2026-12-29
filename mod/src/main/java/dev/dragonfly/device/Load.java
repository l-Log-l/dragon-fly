package dev.dragonfly.device;

import dev.dragonfly.api.device.Ballast;
import dev.dragonfly.block.BlockTraits;
import dev.dragonfly.block.Fluids;
import dev.dragonfly.construct.Numbers;
import dev.dragonfly.engine.protocol.Orders;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.Vec3;

/**
 * Груз.
 *
 * @param mass кг
 * @param at   середина
 * @param size стороны, блоков
 */
public record Load(double mass, Vec3 at, Vec3 size) implements Ballast, Fitting {
	/** Тяжелее и длиннее не бывает. */
	private static final double HEAVIEST = 1e9, LONGEST = 4096;

	public static Load of(double mass) {
		return new Load(Numbers.within(mass, 0, HEAVIEST, "вес"), MIDDLE, new Vec3(1, 1, 1));
	}

	public static double weight(BlockState state) {
		return BlockTraits.of(Block.getId(state)).mass();
	}

	public static double weight(Fluid fluid) {
		return Fluids.density(fluid);
	}

	@Override
	public Load at(double x, double y, double z) {
		return new Load(mass, Fitting.at(x, y, z), size);
	}

	@Override
	public Load size(double x, double y, double z) {
		return new Load(mass, at, new Vec3(Numbers.within(x, 0, LONGEST, "сторона"), Numbers.within(y, 0, LONGEST, "сторона"), Numbers.within(z, 0, LONGEST, "сторона")));
	}

	@Override
	public boolean idle() {
		return mass == 0;
	}

	@Override
	public void fit(Orders orders, long body, Vec3i cell, int slot, double gravity) {
		orders.ballast(body, cell.getX(), cell.getY(), cell.getZ(), slot, Fitting.point(cell.getX(), at.x), Fitting.point(cell.getY(), at.y), Fitting.point(cell.getZ(), at.z),
				(float) size.x, (float) size.y, (float) size.z, (float) mass);
	}
}
