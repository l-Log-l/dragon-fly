package dev.dragonfly.client.ui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.jspecify.annotations.Nullable;

/** Кнопка: под мышью чуть приподнимается, пока держат — вдавлена, отпустили — подскакивает. */
public class Button extends Control {
	public static final int HEIGHT = 20, BIG = 24;

	private final Runnable work;
	private final Spring down = new Spring(55, 0.45);
	private Metal metal = Metal.SLATE;
	private @Nullable Icon icon;
	private boolean block;

	public Button(Component name, Runnable work) {
		super(font().width(name) + 20, HEIGHT, name);
		this.work = work;
	}

	public Button metal(Metal now) {
		metal = now;
		return this;
	}

	/** Значок перед надписью; без надписи — он один посередине. */
	public Button icon(Icon now) {
		icon = now;
		setWidth(getWidth() + font().width(now.text) + 3);
		return this;
	}

	/** Главная на экране: толще и блочными буквами. */
	public Button big() {
		block = true;
		metal = Metal.COPPER;
		setHeight(BIG);
		return this;
	}

	@Override
	protected void paint(GuiGraphics graphics, int mouseX, int mouseY, boolean off) {
		Metal now = off ? Metal.STONE : metal;
		int deep = block ? 4 : 3, tall = block ? 8 : 7;
		boolean over = !off && isHovered();
		float by = Paint.snap(down.follow(!over ? 0 : held() ? deep - 1 : -1));
		now.lay(new Shape(graphics), getX(), getY(), getWidth(), getHeight(), 2, deep, by, over).show();

		Component name = block ? Paint.block(getMessage()) : getMessage();
		int gap = icon == null || name.getString().isEmpty() ? 0 : 4;
		int mark = icon == null ? 0 : font().width(icon.text) - 1, words = Math.min(font().width(name) - 1, getWidth() - 6 - mark - gap);
		int x = getX() + (getWidth() - mark - gap - Math.max(words, 0)) / 2, y = getY() + (getHeight() - deep - tall) / 2;
		graphics.pose().pushMatrix();
		graphics.pose().translate(0, by);
		if (icon != null) {
			graphics.drawString(font(), icon.text, x, y, now.ink, false);
		}
		if (words > 0) {
			graphics.drawString(font(), Paint.clip(name, words + 1), x + mark + gap, y, now.ink, false);
		}
		graphics.pose().popMatrix();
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
