package dev.dragonfly.client.ui;

import java.util.List;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.jspecify.annotations.Nullable;

/** Сообщение на всю ширину: тёмная плашка с янтарным краем. Сказать нечего — её нет. */
public final class Note implements Column.Row {
	private final Icon icon;
	private final Supplier<@Nullable Component> text;
	private List<FormattedCharSequence> lines = List.of();
	private int x, y, width;

	public Note(Icon icon, Supplier<@Nullable Component> text) {
		this.icon = icon;
		this.text = text;
	}

	@Override
	public int fit(int wide) {
		width = wide;
		Component now = text.get();
		lines = now == null ? List.of() : Minecraft.getInstance().font.split(now, wide - 34);
		return lines.isEmpty() ? 0 : lines.size() * Paint.STEP + 11 + 6;
	}

	@Override
	public void move(int left, int top) {
		x = left;
		y = top + 6;
	}

	@Override
	public void draw(GuiGraphics graphics, int mouseX, int mouseY, float part) {
		if (lines.isEmpty()) {
			return;
		}
		Font font = Minecraft.getInstance().font;
		int high = lines.size() * Paint.STEP + 11;
		new Shape(graphics).plate(x, y, width, high, 2, Paint.DEEP).rect(x, y + 2, x + 2, y + high - 2, Paint.AMBER).show();
		graphics.drawString(font, icon.text, x + 9, y + high / 2 - 4, Paint.AMBER, false);
		for (int i = 0; i < lines.size(); i++) {
			graphics.drawString(font, lines.get(i), x + 26, y + 6 + i * Paint.STEP, Paint.CREAM, false);
		}
	}
}
