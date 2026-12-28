package dev.dragonfly.client.ui;

import dev.dragonfly.DragonFly;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

/**
 * Краски экранов Dragon Fly и то, что из них складывают. Мысль у вида одна: листы лёгкие, а всё, чего касаешься, имеет вес. Поэтому листы
 * полупрозрачные и без рамок, а кнопки, переключатели и ползунки — куски металла с толщиной ({@link Metal}), которые проседают и качаются.
 * Картинок нет: всё сложено из прямоугольников и своих букв ({@code tools/letters}).
 */
public final class Paint {
	/** Тёмная вода от глубины к свету: дно, углубление, лист, карточка на нём, она же под мышью, черта, край листа. */
	public static final int INK = 0xFF07100E, DEEP = 0xFF0C1A17, SHEET = 0xE610211D, CARD = 0xF01A342E, LIT = 0xF024483F, LINE = 0xFF2F584D, EDGE = 0xFF4D8272;
	/** Надписи: главная — парусина, пояснение, приглушённая; янтарь — заголовок и то, что сменили. */
	public static final int CREAM = 0xFFF6ECD6, SAGE = 0xFFA9BFAE, MOSS = 0xFF7D9A8C, AMBER = 0xFFFFC65A;
	/** Шаг строк и ширина, после которой текст переносится: длинную строку глаз теряет. */
	public static final int STEP = 10, TEXT = 400;

	private static final Style BLOCK = Style.EMPTY.withFont(new FontDescription.Resource(DragonFly.id("block")));

	private Paint() {
	}

	/** Та же надпись блочными буквами. Они только заглавные; каких нет, те нарисует обычный шрифт. */
	public static MutableComponent block(Component text) {
		return block(text.getString().toUpperCase(Locale.ROOT));
	}

	public static MutableComponent block(String text) {
		return Component.literal(text).withStyle(BLOCK);
	}

	/** Не поместилось — обрывает многоточием. */
	public static Component clip(Component text, int width) {
		Font font = Minecraft.getInstance().font;
		if (font.width(text) <= width) {
			return text;
		}
		Component dots = Component.literal("…").withStyle(text.getStyle());
		return Component.literal(font.substrByWidth(text, Math.max(width - font.width(dots), 0)).getString()).withStyle(text.getStyle()).append(dots);
	}

	/** Ближайшая точка экрана: между ними буквы размажутся. */
	public static float snap(double value) {
		int scale = Minecraft.getInstance().getWindow().getGuiScale();
		return Math.round(value * scale) / (float) scale;
	}

	/** Лист, на котором лежит всё остальное. */
	public static void sheet(GuiGraphics graphics, int x, int y, int width, int height) {
		new Shape(graphics).plate(x, y, width, height, 4, SHEET).rect(x + 4, y, x + width - 4, y + 1, EDGE).rect(x + 4, y + height - 1, x + width - 4, y + height, INK).show();
	}

	/** Карточка: светлая черта сверху, тёмная снизу. */
	public static void card(GuiGraphics graphics, int x, int y, int width, int height, boolean over) {
		new Shape(graphics).plate(x, y, width, height, 2, over ? LIT : CARD).rect(x + 2, y, x + width - 2, y + 1, over ? 0xFF3C6E60 : 0xFF28493F)
				.rect(x + 2, y + height - 1, x + width - 2, y + height, DEEP).show();
	}

	/** Углубление: в нём пишут, по нему ездят. */
	static Shape well(Shape to, float x, float y, float width, float height) {
		return to.plate(x, y, width, height, 1, INK).rect(x + 1, y + height, x + width - 1, y + height + 1, 0x30A9BFAE);
	}

	/** Рамка вокруг того, что выбрано с клавиатуры. */
	static void ring(GuiGraphics graphics, int x, int y, int width, int height) {
		int left = x - 3, top = y - 3, right = x + width + 3, bottom = y + height + 3;
		new Shape(graphics).rect(left + 1, top, right - 1, top + 1, CREAM).rect(left + 1, bottom - 1, right - 1, bottom, CREAM).rect(left, top + 1, left + 1, bottom - 1, CREAM)
				.rect(right - 1, top + 1, right, bottom - 1, CREAM).show();
	}
}
