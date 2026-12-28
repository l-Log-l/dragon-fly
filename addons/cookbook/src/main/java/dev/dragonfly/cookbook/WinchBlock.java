package dev.dragonfly.cookbook;

import dev.dragonfly.api.physics.Rope;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;

/** Рецепт: лебёдка. Есть сигнал — наматывает верёвки, которые к ней привязаны, нет — опускает груз, пока он не ляжет. */
public final class WinchBlock extends MachineBlock {
	/** Блоков в секунду и ньютонов на единицу сигнала. */
	private static final double SPEED = 0.2, FORCE = 40_000;

	WinchBlock(Properties properties) {
		super(properties);
	}

	//region winch
	@Override
	int work(ServerLevel level, BlockPos pos, Direction way, int signal) {
		boolean busy = false;
		for (Rope rope : Rope.at(level, pos)) {
			if (signal > 0) {
				// до последнего блока; тяжелее, чем по силам, не поднимет, но и не уронит: держит тормоз
				rope.reel(1, signal * SPEED, signal * FORCE);
			} else if (rope.span() > rope.length() - 1) {
				rope.reel(256, 2);
				busy = true;
			} else {
				// верёвка провисла на целый блок — значит, груз лежит
				rope.stop();
			}
		}
		return busy ? 2 : 0;
	}
	//endregion
}
