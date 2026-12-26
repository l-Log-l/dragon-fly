package dev.dragonfly.bench.client;

import com.mojang.blaze3d.opengl.GlTexture;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** Откуда читать готовый кадр: в 1.21.11 это просто текстура, буфер к ней заводим сами. */
final class Screen {
	private static int buffer;

	private Screen() {
	}

	static void bind() {
		if (buffer == 0) {
			buffer = GL30.glGenFramebuffers();
		}
		GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, buffer);
		int texture = ((GlTexture) Minecraft.getInstance().getMainRenderTarget().getColorTexture()).glId();
		GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
	}
}
