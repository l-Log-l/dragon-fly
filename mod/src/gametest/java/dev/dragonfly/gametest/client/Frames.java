package dev.dragonfly.gametest.client;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import javax.imageio.ImageIO;

/** Сравнение двух снимков. Низ с рукой и панелью не в счёт. */
final class Frames {
	private Frames() {
	}

	/** Доля заметно сменившихся точек. */
	static double changed(Path before, Path after) {
		return changed(before, after, 1, 40);
	}

	/**
	 * Доля сменившихся квадратиков.
	 *
	 * @param size сторона квадратика, точек: сравнивается его средний цвет, и сдвиг на полточки уже не виден
	 * @param much на сколько из 255 должен смениться хоть один цвет
	 */
	static double changed(Path before, Path after, int size, int much) {
		BufferedImage a = read(before), b = read(after);
		int across = a.getWidth() / size, down = a.getHeight() * 3 / 4 / size, count = 0;
		for (int x = 0; x < across; x++) {
			for (int y = 0; y < down; y++) {
				int[] one = color(a, x * size, y * size, size), other = color(b, x * size, y * size, size);
				count += Math.abs(one[0] - other[0]) > much || Math.abs(one[1] - other[1]) > much || Math.abs(one[2] - other[2]) > much ? 1 : 0;
			}
		}
		return (double) count / (across * down);
	}

	private interface Hue {
		boolean fits(int red, int green, int blue);
	}

	/** Доля точек такого цвета. Место на снимке — в долях его сторон. */
	private static double share(Path shot, double left, double top, double right, double bottom, Hue hue) {
		BufferedImage image = read(shot);
		int count = 0, all = 0;
		for (int x = (int) (left * image.getWidth()); x < right * image.getWidth(); x++) {
			for (int y = (int) (top * image.getHeight()); y < bottom * image.getHeight(); y++) {
				int color = image.getRGB(x, y);
				count += hue.fits(color >> 16 & 255, color >> 8 & 255, color & 255) ? 1 : 0;
				all++;
			}
		}
		return (double) count / all;
	}

	/** Доля точек, в которых синего больше, чем красного. */
	static double blue(Path shot, double left, double top, double right, double bottom) {
		return share(shot, left, top, right, bottom, (red, green, blue) -> blue > red + 10);
	}

	/** Доля точек цвета дневного неба: вода темнее. */
	static double sky(Path shot, double left, double top, double right, double bottom) {
		return share(shot, left, top, right, bottom, (red, green, blue) -> blue > 170 && blue > red + 10);
	}

	/** Доля точек, в которых зелёного больше всего. */
	static double green(Path shot, double left, double top, double right, double bottom) {
		return share(shot, left, top, right, bottom, (red, green, blue) -> green > red + 10 && green > blue + 10);
	}

	/** Доля точек цвета лавы. */
	static double lava(Path shot, double left, double top, double right, double bottom) {
		return share(shot, left, top, right, bottom, (red, green, blue) -> red > 120 && red > blue + 60);
	}

	/** Доля светлых точек. */
	static double bright(Path shot, double left, double top, double right, double bottom) {
		return share(shot, left, top, right, bottom, (red, green, blue) -> blue > 90);
	}

	/** Средний цвет этого места: красный, зелёный, синий. */
	static int[] mean(Path shot, double left, double top, double right, double bottom) {
		BufferedImage image = read(shot);
		int size = (int) Math.min((right - left) * image.getWidth(), (bottom - top) * image.getHeight());
		return color(image, (int) (left * image.getWidth()), (int) (top * image.getHeight()), size);
	}

	private static int[] color(BufferedImage image, int left, int top, int size) {
		int red = 0, green = 0, blue = 0;
		for (int i = 0; i < size * size; i++) {
			int color = image.getRGB(left + i % size, top + i / size);
			red += color >> 16 & 255;
			green += color >> 8 & 255;
			blue += color & 255;
		}
		return new int[] {red / size / size, green / size / size, blue / size / size};
	}

	private static BufferedImage read(Path file) {
		try {
			return ImageIO.read(file.toFile());
		} catch (IOException problem) {
			throw new UncheckedIOException(problem);
		}
	}
}
