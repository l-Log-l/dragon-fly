package dev.dragonfly.client.ore;

import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.jspecify.annotations.Nullable;

/** Заголовок блочными буквами и, если есть что сказать, пояснение под ним. */
public class OreTitle implements OreScroll.Row {
	private final Component title;
	private final @Nullable Component about;
	/** Сколько пустоты сверху: у заголовка страницы её меньше, чем у раздела посреди неё. */
	private final int above;
	private List<FormattedCharSequence> lines = List.of();
	private int x, y, width;

	public OreTitle(Component title, @Nullable Component about, int above) {
		this.title = title;
		this.about = about;
		this.above = above;
	}

	@Override
	public int fit(int wide) {
		width = wide;
		lines = about == null ? List.of() : Minecraft.getInstance().font.split(about, Math.min(wide - 2 * Ore.PAD, Ore.TEXT));
		return above + 8 + (lines.isEmpty() ? 0 : 5 + lines.size() * Ore.LINE) + 8;
	}

	@Override
	public void move(int left, int top) {
		x = left;
		y = top;
	}

	@Override
	public void draw(GuiGraphics graphics, int mouseX, int mouseY, float part) {
		Font font = Minecraft.getInstance().font;
		graphics.drawString(font, OreButton.clip(Ore.block(title), width - 2 * Ore.PAD), x + Ore.PAD, y + above + 1, Ore.WHITE, false);
		for (int i = 0; i < lines.size(); i++) {
			graphics.drawString(font, lines.get(i), x + Ore.PAD, y + above + 13 + i * Ore.LINE, Ore.DIM, false);
		}
	}
}
