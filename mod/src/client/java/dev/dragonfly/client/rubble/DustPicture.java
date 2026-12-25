package dev.dragonfly.client.rubble;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.TextureFormat;
import dev.dragonfly.DragonFly;
import java.io.IOException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ReloadableTexture;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.ARGB;

/**
 * Клубы пыли, просчитанные заранее ({@code tools/dust/make.py}). Вблизи видны её точки, как у всех картинок игры, а вдали их сглаживают
 * уменьшенные копии: у обычной картинки, не из атласа, игра их не делает.
 */
final class DustPicture extends ReloadableTexture {
	static final Identifier ID = DragonFly.id("textures/effect/dust.png");
	/** Самая мелкая копия — 6 точек на клуб: дальше они слились бы с соседними. */
	private static final int COPIES = 5;
	private static boolean ready;

	private DustPicture() {
		super(ID);
	}

	/** Читает её заранее, чтобы первый же удар не остановил кадр. Дальше её перечитывает сама игра, вместе с остальными. */
	static void prepare() {
		if (!ready) {
			ready = true;
			Minecraft.getInstance().getTextureManager().registerAndLoad(ID, new DustPicture());
		}
	}

	@Override
	public TextureContents loadContents(ResourceManager resources) throws IOException {
		return TextureContents.load(resources, ID);
	}

	@Override
	public void apply(TextureContents contents) {
		super.apply(contents);
		sampler = RenderSystem.getSamplerCache().getSampler(AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE, FilterMode.LINEAR, FilterMode.NEAREST, true);
	}

	@Override
	protected void doLoad(NativeImage image) {
		GpuDevice device = RenderSystem.getDevice();
		close();
		texture = device.createTexture(ID::toString, GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, TextureFormat.RGBA8, image.getWidth(), image.getHeight(), 1, COPIES);
		textureView = device.createTextureView(texture);
		NativeImage now = image;
		for (int copy = 0; copy < COPIES; copy++) {
			device.createCommandEncoder().writeToTexture(texture, now, copy, 0, 0, 0, now.getWidth(), now.getHeight(), 0, 0);
			NativeImage next = copy + 1 < COPIES ? half(now) : null;
			if (now != image) {
				now.close();
			}
			now = next;
		}
	}

	/** Вдвое меньше. Чем прозрачнее точка, тем меньше значит её цвет: иначе по краям клубов встала бы тёмная кайма. */
	private static NativeImage half(NativeImage from) {
		NativeImage to = new NativeImage(from.getWidth() / 2, from.getHeight() / 2, false);
		for (int y = 0; y < to.getHeight(); y++) {
			for (int x = 0; x < to.getWidth(); x++) {
				float red = 0, green = 0, blue = 0, all = 0, weight = 0;
				for (int i = 0; i < 4; i++) {
					int pixel = from.getPixel(2 * x + (i & 1), 2 * y + (i >> 1));
					float part = ARGB.alpha(pixel) + 0.5f;
					red += part * ARGB.red(pixel);
					green += part * ARGB.green(pixel);
					blue += part * ARGB.blue(pixel);
					all += ARGB.alpha(pixel);
					weight += part;
				}
				to.setPixel(x, y, ARGB.color(Math.round(all / 4), Math.round(red / weight), Math.round(green / weight), Math.round(blue / weight)));
			}
		}
		return to;
	}
}
