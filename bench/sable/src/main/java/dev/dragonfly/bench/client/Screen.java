package dev.dragonfly.bench.client;

import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL30;

/** Откуда читать готовый кадр: в 1.21.1 у него есть свой буфер. */
final class Screen {
	private Screen() {
	}

	static void bind() {
		GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, Minecraft.getInstance().getMainRenderTarget().frameBufferId);
	}
}
