package dev.dragonfly.client.settings;

import dev.dragonfly.settings.Entry;
import net.minecraft.client.gui.GuiGraphics;

/** Живой пример в углу экрана настроек. */
final class Stage {
	void draw(GuiGraphics graphics, int x, int y, int width, int height) {
		graphics.fillGradient(x, y, x + width, y + height, 0xFF6EA8E8, 0xFFB9D7F2);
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
