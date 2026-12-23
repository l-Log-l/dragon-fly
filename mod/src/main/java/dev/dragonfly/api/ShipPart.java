package dev.dragonfly.api;

import net.minecraft.world.level.block.state.BlockState;

/** Блок, который замечает, что он теперь часть конструкции — или снова просто блок мира. */
public interface ShipPart {
	/**
	 * Блок переезжает вместе со всеми. Соседей у него ещё может не быть.
	 *
	 * @param aboard на конструкцию, а не в мир
	 * @return каким он там встанет
	 */
	BlockState placed(BlockState state, boolean aboard);
}
