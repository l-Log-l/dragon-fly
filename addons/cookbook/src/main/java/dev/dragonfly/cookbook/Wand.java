package dev.dragonfly.cookbook;

import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.Construct;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Items;

/** Рецепт: вихревой стержень спускает постройку, а конструкцию сажает. */
public final class Wand {
	private Wand() {
	}

	//region wand
	public static void register() {
		UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
			if (!player.getItemInHand(hand).is(Items.BREEZE_ROD)) {
				return InteractionResult.PASS;
			}
			if (level instanceof ServerLevel world && player instanceof ServerPlayer who) {
				Construct ship = Construct.at(world, hit.getBlockPos());
				try {
					if (ship == null) {
						Construct.launch(world, hit.getBlockPos(), who);
					} else {
						ship.land(who);
					}
				} catch (AssemblyException refused) {
					// нельзя: слишком большая, чужая, место занято — причина уже на языке игрока
					who.displayClientMessage(refused.reason(), true);
				}
			}
			return InteractionResult.SUCCESS;
		});
	}
	//endregion
}
