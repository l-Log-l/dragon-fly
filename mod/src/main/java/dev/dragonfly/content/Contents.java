package dev.dragonfly.content;

import dev.dragonfly.DragonFly;
import java.util.List;
import java.util.function.Function;
import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/** Блоки и предметы мода. */
public final class Contents {
	public static final DataComponentType<Corners> CORNERS = Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE, DragonFly.id("corners"),
			DataComponentType.<Corners>builder().persistent(Corners.CODEC).networkSynchronized(Corners.STREAM_CODEC).build());

	public static final MalletItem MALLET = item("mallet", MalletItem::new, new Item.Properties().stacksTo(1));
	public static final GlueItem GLUE = item("glue", GlueItem::new, new Item.Properties().stacksTo(1));
	public static final GravityGunItem GRAVITY_GUN = item("gravity_gun", GravityGunItem::new, new Item.Properties().stacksTo(1));
	public static final RopeItem ROPE = item("rope", RopeItem::new, new Item.Properties().stacksTo(16));
	public static final KeelBlock KEEL = block("keel", KeelBlock::new, BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_BROWN).strength(2.5f, 6)
			.sound(SoundType.WOOD).noOcclusion().lightLevel(state -> state.getValue(LaunchBlock.AFLOAT) ? 9 : 0));
	public static final CradleBlock CRADLE = block("cradle", CradleBlock::new, BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_ORANGE).strength(2.5f, 6)
			.sound(SoundType.WOOD).noOcclusion().lightLevel(state -> state.getValue(LaunchBlock.AFLOAT) ? 9 : 0));

	private Contents() {
	}

	private static <I extends Item> I item(String name, Function<Item.Properties, I> kind, Item.Properties properties) {
		ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, DragonFly.id(name));
		return Registry.register(BuiltInRegistries.ITEM, key, kind.apply(properties.setId(key)));
	}

	private static <B extends Block> B block(String name, Function<BlockBehaviour.Properties, B> kind, BlockBehaviour.Properties properties) {
		ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, DragonFly.id(name));
		B block = Registry.register(BuiltInRegistries.BLOCK, key, kind.apply(properties.setId(key)));
		item(name, of -> new BlockItem(block, of), new Item.Properties().useBlockDescriptionPrefix());
		return block;
	}

	/** Вызов регистрирует всё, пока реестры ещё открыты. */
	public static void register() {
		// своя вкладка в творческом режиме, и в ней всё, что есть в моде
		Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, DragonFly.id("tab"), FabricItemGroup.builder().title(Component.translatable("itemGroup.dragonfly"))
				.icon(() -> new ItemStack(CRADLE)).displayItems((parameters, entries) -> List.of(CRADLE, KEEL, GLUE, MALLET, ROPE, GRAVITY_GUN).forEach(entries::accept)).build());
	}
}
