package dev.dragonfly.client.rubble;

import com.mojang.blaze3d.platform.NativeImage;
import dev.dragonfly.block.Debris;
import dev.dragonfly.block.Materials;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Чем становится рассыпавшийся блок: кусочки его же картинки и пыль её цвета. Поэтому каменная гора пылит камнем, а красный песок — красным. */
final class Crumb {
	/** Любая пыль светлее своего вещества и тянется к этому цвету, а истолчённое прозрачное — белое. */
	private static final int PALE = 0xffcfc4aa, FROST = 0xfff3f7fb;
	/** Средний цвет каждой картинки. */
	private static final Reference2IntOpenHashMap<TextureAtlasSprite> COLORS = new Reference2IntOpenHashMap<>();

	final BlockState state;
	final Debris kind;
	final Look look;
	final TextureAtlasSprite sprite;
	/** На что умножают саму картинку: трава и листва в ней серые. */
	final int tint;
	/** Цвет пыли. */
	final int dust;

	private Crumb(BlockState state, TextureAtlasSprite sprite, int tint) {
		this.state = state;
		kind = Materials.debris(state);
		look = Look.of(kind);
		this.sprite = sprite;
		this.tint = tint;
		int own = ARGB.multiply(COLORS.computeIfAbsent(sprite, (TextureAtlasSprite key) -> average(key.contents())), tint);
		dust = ARGB.srgbLerp(look.pale(), own, switch (kind) {
			case SNOW, ICE, GLASS -> FROST;
			default -> PALE;
		});
	}

	/** @param pos где он стоял: от этого зависит цвет травы и листвы */
	static Crumb of(ClientLevel level, BlockState state, BlockPos pos) {
		Minecraft client = Minecraft.getInstance();
		int tint = state.is(Blocks.GRASS_BLOCK) ? -1 : ARGB.opaque(client.getBlockColors().getColor(state, level, pos, 0));
		return new Crumb(state, client.getBlockRenderer().getBlockModelShaper().getParticleIcon(state), tint);
	}

	/** Лежит ли картинка там же, где у всех блоков: у сундуков и им подобных бывает иначе. */
	boolean common() {
		return sprite.atlasLocation().equals(TextureAtlas.LOCATION_BLOCKS);
	}

	/** Видно ли что-нибудь в этом месте картинки; место — от 0 до 1. */
	boolean solid(float u, float v) {
		SpriteContents picture = sprite.contents();
		return !picture.isTransparent(0, Math.min((int) (u * picture.width()), picture.width() - 1), Math.min((int) (v * picture.height()), picture.height() - 1));
	}

	/** Картинки перечитали: прежних больше нет. */
	static void forget() {
		COLORS.clear();
	}

	/** Складывать надо свет, а не числа: у них разный шаг, и квадраты к нему близки. */
	private static int average(SpriteContents picture) {
		NativeImage image = picture.originalImage;
		double red = 0, green = 0, blue = 0, all = 0;
		for (int y = 0; y < picture.height(); y++) {
			for (int x = 0; x < picture.width(); x++) {
				int pixel = image.getPixel(x, y);
				double part = ARGB.alphaFloat(pixel);
				red += part * ARGB.red(pixel) * ARGB.red(pixel);
				green += part * ARGB.green(pixel) * ARGB.green(pixel);
				blue += part * ARGB.blue(pixel) * ARGB.blue(pixel);
				all += part;
			}
		}
		return all == 0 ? PALE : ARGB.color((int) Math.sqrt(red / all), (int) Math.sqrt(green / all), (int) Math.sqrt(blue / all));
	}
}
