package dev.dragonfly.cookbook;

import dev.dragonfly.api.physics.Hook;
import dev.dragonfly.api.physics.Joint;
import dev.dragonfly.api.physics.Motor;
import net.minecraft.core.Direction;

/** Рецепт: подшипник. Крутит всё, что на нём держится; чем сильнее сигнал, тем быстрее. */
public final class BearingBlock extends MoverBlock {
	BearingBlock(Properties properties) {
		super(properties);
	}

	//region bearing
	@Override
	Joint.Plan join(Hook here, Hook there, Direction way) {
		return Joint.hinge(here, there, way);
	}

	@Override
	Motor motor(int signal, double home) {
		return signal > 0 ? Motor.speed(signal * 6) : Motor.reach(home, 90);
	}

	/** Встать блоками можно только ровно, поэтому довернёт до ближайшей четверти. */
	@Override
	double home(double position) {
		return Math.round(position / 90) * 90;
	}
	//endregion
}
