package dev.dragonfly.cookbook;

import dev.dragonfly.api.physics.Hook;
import dev.dragonfly.api.physics.Joint;
import dev.dragonfly.api.physics.Motor;
import net.minecraft.core.Direction;

/** Рецепт: лифт. Этаж — это сила сигнала. */
public final class LiftBlock extends MoverBlock {
	LiftBlock(Properties properties) {
		super(properties);
	}

	//region lift
	@Override
	Joint.Plan join(Hook here, Hook there, Direction way) {
		return Joint.slider(here, there, way).range(0, 15);
	}

	@Override
	Motor motor(int signal, double home) {
		return Motor.reach(signal, 3);
	}

	@Override
	double home(double position) {
		return 0;
	}
	//endregion
}
