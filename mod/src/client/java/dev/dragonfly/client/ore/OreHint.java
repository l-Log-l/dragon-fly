package dev.dragonfly.client.ore;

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
 * Подсказка: синяя табличка с хвостиком. Под мышью появляется не сразу, иначе мелькала бы у всего, мимо чего мышь пролетает; у выбранного с
 * клавиатуры и после щелчка по запертому — тут же. На экране она одна, поэтому и хранится одна на всех.
 */
public final class OreHint {
	private static final long WAIT = 400, GROW = 90;
	private static final int WIDTH = 190, PAD = 6, LINE = 10, TAIL = 4;

	/** О ком сказали последним и когда на него навели. */
	private static @Nullable OreControl owner;
	private static long since;
	/** Кто просит слова в этом кадре. */
	private static @Nullable OreControl next;
	private static @Nullable Component text;

	private OreHint() {
	}

	/** Просит слова на этот кадр. То, на что навели, важнее выбранного с клавиатуры. */
	static void offer(OreControl who, Component what) {
		if (next == null || who.isHovered()) {
			next = who;
			text = what;
		}
	}

	/** Больше не ждать. */
	static void now(OreControl who) {
		owner = who;
		since = Util.getMillis() - WAIT;
	}

	/** Рисует последней, поверх всего. */
	static void draw(GuiGraphics graphics, Font font, int width, int height) {
		OreControl who = next;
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
		float shown = Math.min(1, (now - since - WAIT) / (float) GROW);
		if (shown < 0) {
			return;
		}
		List<FormattedCharSequence> lines = font.split(what, Math.min(WIDTH, width - 2 * PAD - 8));
		int wide = lines.stream().mapToInt(font::width).max().orElse(0) + 2 * PAD - 1, high = lines.size() * LINE - 3 + 2 * PAD;
		ScreenRectangle at = who.getRectangle();
		int middle = at.left() + at.width() / 2, left = Mth.clamp(middle - wide / 2, 4, Math.max(4, width - wide - 4));
		boolean below = at.top() - high - TAIL - 2 < 2;
		int top = below ? at.bottom() + TAIL + 2 : at.top() - TAIL - 2 - high;
		// выезжает на пару точек: глаз успевает заметить, откуда она взялась
		int slide = Math.round((1 - shown) * 3) * (below ? 1 : -1);

		graphics.nextStratum();
		graphics.pose().pushMatrix();
		graphics.pose().translate(0, slide);
		graphics.fill(left, top, left + wide, top + high, Ore.INK);
		graphics.fill(left + 1, top + 1, left + wide - 1, top + high - 1, Ore.BLUE);
		graphics.fill(left + 1, top + 1, left + wide - 1, top + 2, 0x33FFFFFF);
		// хвостик — лесенкой, как вырезанный из точек
		int tail = Mth.clamp(middle, left + 6, left + wide - 7);
		for (int step = 0; step < TAIL; step++) {
			int y = below ? top - step : top + high - 1 + step, half = TAIL - 1 - step;
			graphics.fill(tail - half - 1, y, tail + half + 2, y + 1, Ore.INK);
			if (step < TAIL - 1) {
				graphics.fill(tail - half, y, tail + half + 1, y + 1, Ore.BLUE);
			}
		}
		for (int i = 0; i < lines.size(); i++) {
			graphics.drawString(font, lines.get(i), left + PAD, top + PAD + i * LINE, Ore.WHITE, false);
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
		return owner != null && Util.getMillis() - since >= WAIT && Minecraft.getInstance().screen instanceof OreScreen;
	}
}
