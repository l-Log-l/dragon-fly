package dev.dragonfly.cookbook;

import dev.dragonfly.api.device.Devices;
import dev.dragonfly.api.device.Thrust;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;

/** Рецепт: двигатель. Толкает корабль туда, куда смотрит; чем сильнее сигнал, тем сильнее. */
public final class ThrusterBlock extends MachineBlock {
	/** Н при полном сигнале: столько весят полтора десятка тонн. */
	private static final double FORCE = 150_000;

	ThrusterBlock(Properties properties) {
		super(properties);
	}

	//region thruster
	static void register() {
		Devices.define(Cookbook.THRUSTER, (level, pos, state) ->
				Thrust.along(state.getValue(FACING)).newtons(FORCE).power(level.getBestNeighborSignal(pos) / 15.0));
	}

	@Override
	int work(ServerLevel level, BlockPos pos, Direction way, int signal) {
		// сила зависит от соседа, а о чужих блоках корабль сам не догадается: пусть спросит снова
		Devices.changed(level, pos);
		return 0;
	}
	//endregion
}
