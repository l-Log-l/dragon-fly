package dev.dragonfly.api;

import dev.dragonfly.block.BlockTraits;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Из чего блок — каким его видит физика: по материалам датапаков и по форме. Знают и сервер, и игрок.
 *
 * @param mass     сколько он весит на корабле, кг
 * @param friction трение: лёд 0,035, дуб 0,5, камень 0,65
 * @param bounce   отскок, 0…1
 * @param strength сколько энергии удара поглотит, разрушаясь, кДж; бесконечность — не ломается
 */
public record Material(double mass, double friction, double bounce, double strength) {
	public static Material of(BlockState state) {
		BlockTraits traits = BlockTraits.of(Block.getId(state));
		return new Material(traits.mass(), traits.friction(), traits.bounce(), traits.strength() == BlockTraits.UNBREAKABLE ? Double.POSITIVE_INFINITY : traits.strength());
	}
}
