package dev.dragonfly.client.ore;

import java.util.List;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.jspecify.annotations.Nullable;

/** Цветная полоса с сообщением во всю ширину. Сказать нечего — её нет. */
public class OreNote implements OreScroll.Row {
	private final Icon icon;
	private final int color;
	private final Supplier<@Nullable Component> text;
	private List<FormattedCharSequence> lines = List.of();
	private int x, y, width;

	public OreNote(Icon icon, int color, Supplier<@Nullable Component> text) {
		this.icon = icon;
		this.color = color;
		this.text = text;
	}

	@Override
	public int fit(int wide) {
		width = wide;
		Component now = text.get();
		lines = now == null ? List.of() : Minecraft.getInstance().font.split(now, wide - 2 * Ore.PAD - 26);
		return lines.isEmpty() ? 0 : lines.size() * Ore.LINE + 9 + Ore.PAD;
	}

	@Override
	public void move(int left, int top) {
		x = left;
		y = top;
	}

	@Override
	public void draw(GuiGraphics graphics, int mouseX, int mouseY, float part) {
		if (lines.isEmpty()) {
			return;
		}
		Font font = Minecraft.getInstance().font;
		int high = lines.size() * Ore.LINE + 9, ink = color == Ore.YELLOW ? Ore.INK : Ore.WHITE;
		graphics.fill(x + Ore.PAD, y, x + width - Ore.PAD, y + high, Ore.INK);
		graphics.fill(x + Ore.PAD + 1, y + 1, x + width - Ore.PAD - 1, y + high - 1, color);
		graphics.fill(x + Ore.PAD + 1, y + 1, x + width - Ore.PAD - 1, y + 2, 0x33FFFFFF);
		graphics.drawString(font, icon.text, x + Ore.PAD + 8, y + high / 2 - 3, ink, false);
		for (int i = 0; i < lines.size(); i++) {
			graphics.drawString(font, lines.get(i), x + Ore.PAD + 24, y + 5 + i * Ore.LINE, ink, false);
		}
	}
}
