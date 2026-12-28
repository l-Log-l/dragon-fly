package dev.dragonfly.cookbook;

import dev.dragonfly.api.Construct;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** Рецепт: перо подбрасывает то, на чём стоишь. */
public final class Toss {
	private Toss() {
	}

	//region toss
	public static void register() {
		UseItemCallback.EVENT.register((player, level, hand) -> {
			Construct ship = Construct.under(player);
			if (ship == null || !player.getItemInHand(hand).is(Items.FEATHER)) {
				return InteractionResult.PASS;
			}
			if (!level.isClientSide()) {
				// импульс — масса на скорость: и плот, и крепость подлетят на пять блоков в секунду
				ship.body().applyImpulse(new Vec3(0, ship.body().mass() * 5, 0));
			}
			return InteractionResult.SUCCESS;
		});
	}
	//endregion
}
