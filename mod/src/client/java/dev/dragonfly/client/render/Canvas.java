package dev.dragonfly.client.render;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import dev.dragonfly.DragonFly;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.OutputTarget;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

/**
 * Холст: картинка, которую наши шейдеры рисуют заново в каждом кадре. Нужна она с шейдер-паком: в мир он пускает только свои шейдеры, зато
 * картинку для грани берёт любую. Вот и выходит, что вид у эффекта наш, а свет, тень и туман на нём — от пака.
 */
public final class Canvas extends AbstractTexture {
	/** Под этим именем его видят шейдеры. */
	public final Identifier id;
	/** Точек в ширину и в высоту. */
	public final int wide, high;
	/** Рисовать на нём. */
	public final OutputTarget target;
	private @Nullable TextureTarget sheet;

	public Canvas(String name, int wide, int high) {
		id = DragonFly.id("canvas/" + name);
		this.wide = wide;
		this.high = high;
		target = new OutputTarget("dragonfly_" + name, () -> sheet);
		// вблизи видны точки, как у всех картинок игры, а вдали они сглажены
		sampler = RenderSystem.getSamplerCache().getSampler(AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE, FilterMode.LINEAR, FilterMode.NEAREST, false);
	}

	/** Заводит его, если это первый раз. Очищать незачем: каждый рисует свою клетку целиком. */
	public void open() {
		if (sheet == null) {
			sheet = new TextureTarget("Dragon Fly " + id.getPath(), wide, high, false);
			texture = sheet.getColorTexture();
			textureView = sheet.getColorTextureView();
			Minecraft.getInstance().getTextureManager().register(id, this);
		}
	}
}
