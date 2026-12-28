package dev.dragonfly.client.settings;

import dev.dragonfly.client.ui.Shape;
import dev.dragonfly.settings.Entry;
import net.minecraft.client.gui.GuiGraphics;

/** Живой пример рядом с настройками. */
final class Stage {
	void sky(GuiGraphics graphics, int width, int height) {
		sky(graphics, 0, 0, width, height);
	}

	void sky(GuiGraphics graphics, int x, int y, int width, int height) {
		float middle = y + height * 0.55F;
		new Shape(graphics).fade(x, y, x + width, middle, 0xFF1D4A55, 0xFF6FA59B).fade(x, middle, x + width, y + height, 0xFF6FA59B, 0xFFFFCF9C).show();
	}

	void draw(GuiGraphics graphics, int x, int y, int width, int height) {
	}

	void drop() {
	}

	void tick() {
	}

	/** На эту настройку навели. */
	void look(Entry<?> entry) {
	}

	/** Её ползунок тянут. */
	void felt(Entry<?> entry) {
	}

	/** Её сменили. */
	void chosen(Entry<?> entry) {
	}

	void close() {
	}
}
