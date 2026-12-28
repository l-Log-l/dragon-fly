package dev.dragonfly.cookbook;

import dev.dragonfly.api.Construct;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;

/** Рецепт: двигатель. Толкает корабль туда, куда смотрит; чем сильнее сигнал, тем сильнее. */
public final class ThrusterBlock extends MachineBlock {
	/** Н на единицу сигнала. При полном выйдет 150 000: столько весят полтора десятка тонн. */
	static final double FORCE = 10_000;

	ThrusterBlock(Properties properties) {
		super(properties);
	}

	//region thruster
	@Override
	int work(ServerLevel level, BlockPos pos, Direction way, int signal) {
		Construct ship = Construct.at(level, pos);
		if (ship != null && signal > 0) {
			// way — куда блок смотрит на корабле; куда это в мире, знает корабль. А место можно назвать прямо блоком
			ship.body().applyForce(ship.turnToWorld(way).scale(signal * FORCE), pos);
		}
		// сила действует один тик, поэтому, пока есть сигнал, зовём себя каждый
		return signal > 0 ? 1 : 0;
	}
	//endregion
}
