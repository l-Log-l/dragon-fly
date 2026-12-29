package dev.dragonfly.cookbook;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;

/** Рецепты из docs/api.md, собранные в один мод: их можно и прочесть, и потрогать в игре. */
public final class Cookbook implements ModInitializer {
	public static final String ID = "dragonfly_cookbook";
	private static final List<Block> BLOCKS = new ArrayList<>();

	/** Кода у пробки нет вовсе: сколько она весит и как пружинит, сказано в датапаке. */
	public static final Block CORK = block("cork", Block::new, SoundType.FUNGUS);
	public static final Block THRUSTER = block("thruster", ThrusterBlock::new, SoundType.METAL);
	public static final Block BEARING = block("bearing", BearingBlock::new, SoundType.LODESTONE);
	public static final Block LIFT = block("lift", LiftBlock::new, SoundType.COPPER);
	public static final Block WINCH = block("winch", WinchBlock::new, SoundType.WOOD);
	public static final Block MAGNET = block("magnet", MagnetBlock::new, SoundType.METAL);
	/** У этих четырёх кода тоже нет: что они делают с кораблём, сказано в датапаке. */
	public static final Block PROPELLER = block("propeller", properties -> new FacingBlock(properties.noOcclusion()), SoundType.WOOD);
	public static final Block BALLOON = block("balloon", Block::new, SoundType.WOOL);
	public static final Block WING = block("wing", FacingBlock::new, SoundType.WOOL);
	public static final Block GYROSCOPE = block("gyroscope", properties -> new Block(properties.noOcclusion()), SoundType.COPPER);
	public static final Block HELM = block("helm", properties -> new HelmBlock(properties.noOcclusion()), SoundType.WOOD);
	static final BlockEntityType<HelmBlock.Wheel> WHEEL = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, id("helm"),
			FabricBlockEntityTypeBuilder.create(HelmBlock.Wheel::new, HELM).build());

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(ID, path);
	}

	private static Block block(String name, Function<BlockBehaviour.Properties, Block> kind, SoundType sound) {
		ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, id(name));
		ResourceKey<Item> item = ResourceKey.create(Registries.ITEM, id(name));
		Block block = Registry.register(BuiltInRegistries.BLOCK, key, kind.apply(BlockBehaviour.Properties.of().strength(2, 6).sound(sound).setId(key)));
		Registry.register(BuiltInRegistries.ITEM, item, new BlockItem(block, new Item.Properties().useBlockDescriptionPrefix().setId(item)));
		BLOCKS.add(block);
		return block;
	}

	@Override
	public void onInitialize() {
		Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, id("tab"), FabricItemGroup.builder().title(Component.translatable("itemGroup.dragonfly_cookbook"))
				.icon(() -> new ItemStack(BEARING)).displayItems((parameters, entries) -> BLOCKS.forEach(entries::accept)).build());
		CookbookSettings.init();
		CookbookCommands.register();
		ThrusterBlock.register();
		HelmBlock.register();
		Toss.register();
		Wand.register();
		Owners.register();
		Claims.register();
		ShipNames.register();
		Homes.register();
		Meteor.register();
		Snake.register();
	}
}
