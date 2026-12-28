package dev.dragonfly.client.ui;

import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.jspecify.annotations.Nullable;

/** Заголовок блочными буквами: у страницы — с пояснением, у группы посреди неё — с чертой до края. Черта эта — хвост дракона, с шипами. */
public final class Title implements Column.Row {
	private static final String[] SPINES = {
			".....................#........#.......#......#.....#...................",
			"....................###......###.....###....###...###..............#...",
			".................................................................####..",
			".................................................................######",
			".................................................................####..",
			"...................................................................#...",
	};
	private static final int TIP = SPINES[0].length();

	private final Component title;
	private final @Nullable Component about;
	private final boolean page;
	private List<FormattedCharSequence> lines = List.of();
	private int x, y, width;

	private Title(Component title, @Nullable Component about, boolean page) {
		this.title = title;
		this.about = about;
		this.page = page;
	}

	public static Title page(Component title, @Nullable Component about) {
		return new Title(title, about, true);
	}

	public static Title group(Component title) {
		return new Title(title, null, false);
	}

	@Override
	public int fit(int wide) {
		width = wide;
		lines = about == null ? List.of() : Minecraft.getInstance().font.split(about, Math.min(wide, Paint.TEXT));
		return page ? 10 + 13 + lines.size() * Paint.STEP + 2 : 9 + 15;
	}

	@Override
	public void move(int left, int top) {
		x = left;
		y = top + (page ? 10 : 9);
	}

	@Override
	public void draw(GuiGraphics graphics, int mouseX, int mouseY, float part) {
		Font font = Minecraft.getInstance().font;
		Component name = Paint.clip(Paint.block(title), width);
		graphics.drawString(font, name, x, y, page ? Paint.CREAM : Paint.AMBER, false);
		for (int i = 0; i < lines.size(); i++) {
			graphics.drawString(font, lines.get(i), x, y + 13 + i * Paint.STEP, Paint.SAGE, false);
		}
		if (page) {
			return;
		}
		int from = x + font.width(name) + 5, right = x + width, room = right - from;
		if (room > 12) {
			Shape tail = new Shape(graphics).rect(from, y + 3, right - 6, y + 5, Paint.LINE);
			int cut = Math.max(TIP - room, 0);
			for (int row = 0; row < SPINES.length; row++) {
				tail.dots(right - TIP + cut, y + 1 + row, Paint.EDGE, SPINES[row].substring(cut));
			}
			tail.show();
		}
	}
}
