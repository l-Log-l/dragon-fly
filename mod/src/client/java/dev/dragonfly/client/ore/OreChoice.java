package dev.dragonfly.client.ore;

import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.Mth;

/** Выбор одного из нескольких: кнопки вплотную, выбранная зелёная и нажатая. Не поместились в ряд — встают столбцом. */
public class OreChoice extends OreControl {
	private static final int HEIGHT = 20;

	private final List<Component> names;
	private final IntSupplier at;
	private final IntConsumer pick;
	private boolean column;

	public OreChoice(Component name, List<Component> names, IntSupplier at, IntConsumer pick) {
		super(100, HEIGHT, name);
		this.names = names;
		this.at = at;
		this.pick = pick;
	}

	/** Занимает всю ширину; высота — какая выйдет. */
	public int fit(int width) {
		int widest = names.stream().mapToInt(font()::width).max().orElse(0) + 10;
		column = widest * names.size() > width;
		setSize(width, column ? names.size() * (HEIGHT - 1) + 1 : HEIGHT);
		return getHeight();
	}

	private int left(int i) {
		return column ? 0 : i * (getWidth() - 1) / names.size();
	}

	private int top(int i) {
		return column ? i * (HEIGHT - 1) : 0;
	}

	private int over(double x, double y) {
		for (int i = names.size() - 1; i >= 0; i--) {
			if (x >= getX() + left(i) && y >= getY() + top(i)) {
				return i;
			}
		}
		return 0;
	}

	@Override
	protected void paint(GuiGraphics graphics, int mouseX, int mouseY, boolean off) {
		int now = at.getAsInt(), over = isHovered() ? over(mouseX, mouseY) : -1;
		for (int i = 0; i < names.size(); i++) {
			boolean mine = i == now;
			int x = getX() + left(i), y = getY() + top(i), right = column || i == names.size() - 1 ? getX() + getWidth() : getX() + left(i + 1) + 1;
			Ore.Skin skin = off ? Ore.Skin.OFF : mine ? Ore.Skin.GREEN : Ore.Skin.LIGHT;
			Ore.button(graphics, x, y, right - x, HEIGHT, skin, i == over && !mine, mine);
			int wide = right - x, words = Math.min(font().width(names.get(i)) - 1, wide - 6), text = y + 5 + (mine ? Ore.DEEP : 0);
			graphics.drawString(font(), OreButton.clip(names.get(i), words + 1), x + (wide - words) / 2, text, skin.text, false);
			if (mine) {
				int line = Mth.clamp(wide / 5, 8, 24);
				graphics.fill(x + (wide - line) / 2, y + HEIGHT - 3, x + (wide + line) / 2, y + HEIGHT - 2, skin.text);
			}
		}
	}

	@Override
	protected void press(double x, double y) {
		int now = over(x, y);
		if (now != at.getAsInt()) {
			pick.accept(now);
		}
	}

	@Override
	protected boolean key(KeyEvent event) {
		int way = event.isRight() ? 1 : event.isLeft() ? -1 : 0, now = at.getAsInt();
		if (way == 0 && !event.isSelection()) {
			return false;
		}
		// пробел и Enter идут по кругу, стрелки — до края
		int to = way == 0 ? (now + 1) % names.size() : Math.clamp(now + way, 0, names.size() - 1);
		if (to != now) {
			playDownSound(Minecraft.getInstance().getSoundManager());
			pick.accept(to);
		}
		return true;
	}

	@Override
	protected MutableComponent createNarrationMessage() {
		return CommonComponents.optionNameValue(getMessage(), names.get(at.getAsInt()));
	}
}
