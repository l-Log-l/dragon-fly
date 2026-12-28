package dev.dragonfly.client.ui;

import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

/**
 * Подсказка: светлая бирка с хвостиком. Под мышью появляется не сразу, иначе мелькала бы у всего, мимо чего мышь пролетает; у выбранного с
 * клавиатуры и после щелчка по запертому — тут же. На экране она одна, поэтому и хранится одна на всех.
 */
public final class Hint {
	private static final long WAIT = 400;
	private static final int WIDTH = 190, PAD = 6, TAIL = 3;

	/** О ком сказали последним и когда на него навели. */
	private static @Nullable Control owner;
	private static long since;
	/** Кто просит слова в этом кадре. */
	private static @Nullable Control next;
	private static @Nullable Component text;
	private static final Spring RISE = new Spring(34, 0.55);

	private Hint() {
	}

	/** Просит слова на этот кадр. То, на что навели, важнее выбранного с клавиатуры. */
	static void offer(Control who, Component what) {
		if (next == null || who.isHovered()) {
			next = who;
			text = what;
		}
	}

	/** Больше не ждать. */
	static void now(Control who) {
		owner = who;
		since = Util.getMillis() - WAIT;
	}

	/** Рисует последней, поверх всего. */
	static void draw(GuiGraphics graphics, Font font, int width, int height) {
		Control who = next;
		Component what = text;
		next = null;
		text = null;
		if (who == null || what == null) {
			owner = null;
			return;
		}
		long now = Util.getMillis();
		if (who != owner) {
			owner = who;
			since = who.isHovered() ? now : now - WAIT;
		}
		if (now - since < WAIT) {
			RISE.put(4);
			return;
		}
		List<FormattedCharSequence> lines = font.split(what, Math.min(WIDTH, width - 2 * PAD - 8));
		int wide = lines.stream().mapToInt(font::width).max().orElse(0) + 2 * PAD - 1, high = lines.size() * Paint.STEP - 3 + 2 * PAD;
		ScreenRectangle at = who.getRectangle();
		int middle = at.left() + at.width() / 2, left = Mth.clamp(middle - wide / 2, 4, Math.max(4, width - wide - 4));
		boolean below = at.top() - high - TAIL - 3 < 2;
		int top = below ? at.bottom() + TAIL + 3 : at.top() - TAIL - 3 - high;

		graphics.nextStratum();
		graphics.pose().pushMatrix();
		// выскакивает из того, о чём говорит: глаз успевает заметить, откуда она взялась
		graphics.pose().translate(0, Paint.snap(RISE.follow(0) * (below ? -1 : 1)));
		Shape tag = new Shape(graphics).plate(left + 1, top + 2, wide, high, 2, 0x50000000).plate(left, top, wide, high, 2, Paint.CREAM);
		int tail = Mth.clamp(middle, left + 6, left + wide - 7);
		for (int step = 0; step < TAIL; step++) {
			int y = below ? top - 1 - step : top + high + step, half = TAIL - 1 - step;
			tag.rect(tail - half, y, tail + half + 1, y + 1, Paint.CREAM);
		}
		tag.show();
		for (int i = 0; i < lines.size(); i++) {
			graphics.drawString(font, lines.get(i), left + PAD, top + PAD + i * Paint.STEP, Paint.INK, false);
		}
		graphics.pose().popMatrix();
	}

	/** Экран закрыт: говорить больше не о чем. */
	static void forget() {
		owner = next = null;
		text = null;
	}

	/** Видна ли она сейчас — для проверок. */
	public static boolean shown() {
		return owner != null && Util.getMillis() - since >= WAIT && Minecraft.getInstance().screen instanceof SheetScreen;
	}
}
