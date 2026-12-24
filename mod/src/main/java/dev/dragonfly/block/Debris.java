package dev.dragonfly.block;

import com.mojang.serialization.Codec;
import java.util.Locale;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;

/** На что рассыпается вещество, когда в него врезаются: этим оно пылит и этим звучит. Сам цвет — всегда от настоящего блока. */
public enum Debris implements StringRepresentable {
	STONE, SOIL, SAND, GRAVEL, WOOD, METAL, GLASS, ICE, SNOW, CLOTH, LEAVES, JELLY, NOTHING;

	public static final Codec<Debris> CODEC = StringRepresentable.fromEnum(Debris::values);

	/** Догадка о блоке, чей материал об этом молчит. */
	static Debris guess(BlockState state) {
		SoundType sound = state.getSoundType();
		if (sound == SoundType.GLASS || sound == SoundType.AMETHYST) {
			return GLASS;
		}
		if (sound == SoundType.METAL || sound == SoundType.COPPER || sound == SoundType.NETHERITE_BLOCK || sound == SoundType.CHAIN || sound == SoundType.ANVIL) {
			return METAL;
		}
		if (sound == SoundType.WOOL) {
			return CLOTH;
		}
		if (sound == SoundType.SLIME_BLOCK || sound == SoundType.HONEY_BLOCK) {
			return JELLY;
		}
		if (state.is(BlockTags.SAND)) {
			return SAND;
		}
		if (state.is(BlockTags.ICE)) {
			return ICE;
		}
		if (state.is(BlockTags.SNOW)) {
			return SNOW;
		}
		if (state.is(BlockTags.MINEABLE_WITH_AXE)) {
			return WOOD;
		}
		if (state.is(BlockTags.MINEABLE_WITH_HOE) || !state.blocksMotion()) {
			return LEAVES;
		}
		return state.is(BlockTags.MINEABLE_WITH_SHOVEL) ? SOIL : STONE;
	}

	@Override
	public String getSerializedName() {
		return name().toLowerCase(Locale.ROOT);
	}
}
