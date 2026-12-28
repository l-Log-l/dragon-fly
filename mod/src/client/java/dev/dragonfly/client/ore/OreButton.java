package dev.dragonfly.client.ore;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.jspecify.annotations.Nullable;

/** Кнопка. Пока держат — опущена. */
public class OreButton extends OreControl {
	public static final int HEIGHT = 20, BIG = 24;

	private final Runnable work;
	private Ore.Skin skin = Ore.Skin.LIGHT;
	private @Nullable Icon icon;
	private boolean block;

	public OreButton(Component name, Runnable work) {
		super(font().width(name) + 20, HEIGHT, name);
		this.work = work;
	}

	public OreButton skin(Ore.Skin now) {
		skin = now;
		return this;
	}

	/** Значок перед надписью; без надписи — он один посередине. */
	public OreButton icon(Icon now) {
		icon = now;
		setWidth(getWidth() + font().width(now.text) + 3);
		return this;
	}

	/** Главная на экране: выше и блочными буквами. */
	public OreButton big() {
		block = true;
		setHeight(BIG);
		return this;
	}

	@Override
	protected void paint(GuiGraphics graphics, int mouseX, int mouseY, boolean off) {
		Ore.Skin now = off ? Ore.Skin.OFF : skin;
		boolean down = !off && isHovered() && held();
		Ore.button(graphics, getX(), getY(), getWidth(), getHeight(), now, isHovered(), down);
		Component name = block ? Ore.block(getMessage()) : getMessage();
		int gap = icon == null || name.getString().isEmpty() ? 0 : 4;
		int mark = icon == null ? 0 : font().width(icon.text) - 1, words = Math.min(font().width(name) - 1, getWidth() - 6 - mark - gap);
		int x = getX() + (getWidth() - mark - gap - Math.max(words, 0)) / 2, y = getY() + 1 + (down ? Ore.DEEP : 0) + (getHeight() - 4 - 7) / 2;
		if (icon != null) {
			graphics.drawString(font(), icon.text, x, y, now.text, false);
		}
		if (words > 0) {
			graphics.drawString(font(), clip(name, words + 1), x + mark + gap, y, now.text, false);
		}
	}

	/** Не поместилось — обрывает многоточием. */
	static Component clip(Component text, int width) {
		if (font().width(text) <= width) {
			return text;
		}
		Component dots = Component.literal("…").withStyle(text.getStyle());
		MutableComponent cut = Component.literal(font().substrByWidth(text, width - font().width(dots)).getString()).withStyle(text.getStyle());
		return cut.append(dots);
	}

	@Override
	protected void press(double x, double y) {
		work.run();
	}

	@Override
	protected MutableComponent createNarrationMessage() {
		return wrapDefaultNarrationMessage(getMessage());
	}
}
