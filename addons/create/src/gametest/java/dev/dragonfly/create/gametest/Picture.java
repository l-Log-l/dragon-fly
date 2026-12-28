package dev.dragonfly.create.gametest;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** Снимок и то, чем он отличается от другого. */
record Picture(String name, int width, int height, int[] pixels) {
	/** Столько из 255 глаз ещё не замечает: тень на гранях у корабля и у мира считают по-разному. */
	private static final int EYE = 20;

	static Picture take(ClientGameTestContext context, String name) {
		Path file = context.takeScreenshot(name);
		try (InputStream in = Files.newInputStream(file); NativeImage image = NativeImage.read(in)) {
			return new Picture(name, image.getWidth(), image.getHeight(), image.getPixels());
		} catch (IOException problem) {
			throw new UncheckedIOException(problem);
		}
	}

	/** Какая доля картинки, в процентах, выглядит иначе. */
	double apart(Picture other) {
		int apart = 0;
		for (int i = 0; i < pixels.length; i++) {
			int a = pixels[i], b = other.pixels[i];
			if (Math.abs((a >> 16 & 255) - (b >> 16 & 255)) > EYE || Math.abs((a >> 8 & 255) - (b >> 8 & 255)) > EYE || Math.abs((a & 255) - (b & 255)) > EYE) {
				apart++;
			}
		}
		return 100.0 * apart / pixels.length;
	}
}
