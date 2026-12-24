package dev.dragonfly.client.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.TextureFormat;
import dev.dragonfly.DragonFly;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

/**
 * Насколько далеко то, что уже нарисовано в этом кадре. Читать это из самого кадра, пока в него рисуют, нельзя, поэтому берётся копия, — и
 * только в тех кадрах, где она нужна: пыли, чтобы таять у земли и стен, а не обрезаться о них.
 */
public final class SceneDepth extends AbstractTexture {
	/** Под этим именем её видят шейдеры. */
	public static final Identifier ID = DragonFly.id("scene_depth");
	private static @Nullable SceneDepth instance;

	private SceneDepth() {
		sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
	}

	/** Запоминает нынешний кадр. {@code false} — глубины у него нет. */
	public static boolean take() {
		RenderTarget target = Minecraft.getInstance().getMainRenderTarget();
		GpuTexture from = RenderSystem.outputDepthTextureOverride != null ? RenderSystem.outputDepthTextureOverride.texture() : target.getDepthTexture();
		if (from == null) {
			return false;
		}
		if (instance == null) {
			instance = new SceneDepth();
			Minecraft.getInstance().getTextureManager().register(ID, instance);
		}
		instance.copy(from);
		return true;
	}

	private void copy(GpuTexture from) {
		GpuDevice device = RenderSystem.getDevice();
		int width = from.getWidth(0), height = from.getHeight(0);
		if (texture == null || texture.getWidth(0) != width || texture.getHeight(0) != height) {
			close();
			texture = device.createTexture(() -> "Dragon Fly scene depth", GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT, TextureFormat.DEPTH32, width, height, 1, 1);
			textureView = device.createTextureView(texture);
		}
		device.createCommandEncoder().copyTextureToTexture(from, texture, 0, 0, 0, 0, 0, width, height);
	}
}
