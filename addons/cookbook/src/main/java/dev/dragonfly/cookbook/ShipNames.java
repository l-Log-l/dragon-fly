package dev.dragonfly.cookbook;

import com.mojang.serialization.Codec;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.ConstructData;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Рецепт: корабль можно назвать биркой. Рисует имя {@code NamePlates} у игрока. */
public final class ShipNames {
	//region names
	/** Имя корабля. {@code shown}: его знают и те, кто корабль видит. */
	public static final ConstructData<String> NAME =
			ConstructData.create(Cookbook.id("name"), Codec.STRING, "").shown(ByteBufCodecs.STRING_UTF8);

	public static void register() {
		UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
			ItemStack tag = player.getItemInHand(hand);
			Component name = tag.get(DataComponents.CUSTOM_NAME);
			Construct ship = Construct.at(level, hit.getBlockPos());
			if (ship == null || name == null || !tag.is(Items.NAME_TAG)) {
				return InteractionResult.PASS;
			}
			if (!level.isClientSide()) {
				ship.set(NAME, name.getString());
				tag.consume(1, player);
			}
			return InteractionResult.SUCCESS;
		});
	}
	//endregion

	private ShipNames() {
	}
}
