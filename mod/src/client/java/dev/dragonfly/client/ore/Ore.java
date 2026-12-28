package dev.dragonfly.client.ore;

import dev.dragonfly.DragonFly;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

/**
 * Вид новых меню Bedrock (Ore UI): цвета, коробки с кромкой и блочные надписи. Всё нарисовано прямоугольниками и своим шрифтом
 * ({@code tools/letters}), картинок оттуда здесь нет.
 */
public final class Ore {
	/** Серые, от светлого к тёмному. */
	public static final int WHITE = 0xFFFFFFFF, HEAD = 0xFFE6E8EB, PALE = 0xFFD0D1D4, DIM = 0xFFB1B2B5, FAINT = 0xFF8C8D90, LIP = 0xFF5A5B5C, SLAB = 0xFF48494A,
			SEAM = 0xFF333334, FLOOR = 0xFF313233, WELL = 0xFF242425, INK = 0xFF1E1E1F;
	public static final int GREEN = 0xFF3C8527, LIME = 0xFF6CC349, RED = 0xFFC33636, BLUE = 0xFF2E6BE5, YELLOW = 0xFFFFE866;
	/** Поле у края панели, шаг строк и ширина, после которой текст переносится: длинную строку глаз теряет. */
	public static final int PAD = 12, LINE = 10, TEXT = 420;
	/** Высота нижней кромки: на столько кнопка и опускается, когда её нажали. */
	static final int DEEP = 2;

	/** Как окрашена кнопка: лицо, оно же под мышью, кромка снизу, надпись, рамка и два блика — сверху слева и снизу справа. */
	public enum Skin {
		LIGHT(PALE, DIM, 0xFF58585A, INK, INK, 0x99FFFFFF, 0x66FFFFFF),
		GREEN(Ore.GREEN, 0xFF2A641C, 0xFF1D4D13, WHITE, INK, 0x40FFFFFF, 0x1AFFFFFF),
		RED(Ore.RED, 0xFFAD1D1D, 0xFF7A1717, WHITE, INK, 0x40FFFFFF, 0x1AFFFFFF),
		/** Нажать нельзя. */
		OFF(PALE, PALE, DIM, SLAB, FAINT, 0x33FFFFFF, 0x1AFFFFFF);

		final int face, over, edge, text, frame, shine, glow;

		Skin(int face, int over, int edge, int text, int frame, int shine, int glow) {
			this.face = face;
			this.over = over;
			this.edge = edge;
			this.text = text;
			this.frame = frame;
			this.shine = shine;
			this.glow = glow;
		}
	}

	private static final Style BLOCK = Style.EMPTY.withFont(new FontDescription.Resource(DragonFly.id("block")));

	private Ore() {
	}

	/** Та же надпись блочными буквами. Они только заглавные; каких нет, те нарисует обычный шрифт. */
	public static MutableComponent block(Component text) {
		return block(text.getString().toUpperCase(Locale.ROOT));
	}

	static MutableComponent block(String text) {
		return Component.literal(text).withStyle(BLOCK);
	}

	/** Кнопка: рамка, лицо с бликами и тёмная кромка снизу. Нажатая — без кромки и ниже. */
	static void button(GuiGraphics graphics, int x, int y, int width, int height, Skin skin, boolean over, boolean down) {
		int top = down ? y + DEEP : y, right = x + width, bottom = y + height, low = down ? bottom - 1 : bottom - 1 - DEEP;
		graphics.fill(x, top, right, bottom, skin.frame);
		graphics.fill(x + 1, top + 1, right - 1, low, over || down ? skin.over : skin.face);
		if (!down) {
			graphics.fill(x + 1, low, right - 1, bottom - 1, skin.edge);
		}
		shine(graphics, x + 1, top + 1, right - 1, low, skin.shine, skin.glow);
	}

	/** Блик по внутреннему краю: ярче сверху и слева. */
	private static void shine(GuiGraphics graphics, int left, int top, int right, int bottom, int shine, int glow) {
		graphics.fill(left, top, right - 1, top + 1, shine);
		graphics.fill(left, top + 1, left + 1, bottom - 1, shine);
		graphics.fill(left + 1, bottom - 1, right, bottom, glow);
		graphics.fill(right - 1, top, right, bottom - 1, glow);
	}

	/** Полоса: дорожка ползунка, половина переключателя. */
	static void strip(GuiGraphics graphics, int x, int y, int width, int height, int color, boolean off) {
		graphics.fill(x, y, x + width, y + height, off ? FAINT : INK);
		graphics.fill(x + 1, y + 1, x + width - 1, y + height - 1, off ? PALE : color);
		if (!off && width > 3) {
			graphics.fill(x + 1, y + 1, x + width - 1, y + 2, 0x33FFFFFF);
		}
	}

	/** Кусок панели: светлая черта сверху, тёмная снизу — соседние куски видны без рамок. */
	public static void slab(GuiGraphics graphics, int x, int y, int width, int height) {
		graphics.fill(x, y, x + width, y + height, SLAB);
		graphics.fill(x, y, x + width, y + 1, LIP);
		graphics.fill(x, y + height - 1, x + width, y + height, SEAM);
	}

	/** Углубление: в нём пишут и в нём лежат списки. */
	public static void well(GuiGraphics graphics, int x, int y, int width, int height, boolean off) {
		graphics.fill(x, y, x + width, y + height, off ? FAINT : INK);
		graphics.fill(x + 1, y + 1, x + width - 1, y + height - 1, off ? PALE : FLOOR);
		graphics.fill(x + 1, y + 1, x + width - 1, y + 1 + DEEP, off ? DIM : WELL);
	}

	/** Рамка вокруг того, что выбрано с клавиатуры. */
	static void ring(GuiGraphics graphics, int x, int y, int width, int height) {
		graphics.renderOutline(x - 2, y - 2, width + 4, height + 4, WHITE);
	}
}
