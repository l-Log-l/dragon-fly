package dev.dragonfly.client.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** Поле ввода: углубление, а пока в нём пишут — с янтарной чертой. Рамка снаружи самой строки, поэтому ставить его — через {@link #place}. */
public class Field extends EditBox {
	public static final int HEIGHT = 18;
	private static final int PAD = 5;

	private Runnable done = () -> {
	};
	private String before = "";

	public Field(Component name, int most) {
		super(Minecraft.getInstance().font, 100, HEIGHT - 2 * PAD, name);
		setBordered(false);
		setTextShadow(false);
		setTextColor(Paint.CREAM);
		setMaxLength(most);
	}

	/** Что сделать, когда дописали: нажали Enter или ушли в другое место. */
	public Field done(Runnable work) {
		done = work;
		return this;
	}

	/** Место вместе с рамкой. */
	public void place(int x, int y, int width) {
		setWidth(width - 2 * PAD);
		setPosition(x + PAD, y + PAD + 1);
	}

	@Override
	public void setFocused(boolean now) {
		boolean was = isFocused();
		super.setFocused(now);
		if (now && !was) {
			before = getValue();
		} else if (was && !now) {
			done.run();
		}
	}

	/** Передумал: в строке снова то, что было до правки. */
	public void cancel() {
		setValue(before);
		setFocused(false);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (isFocused() && event.isConfirmation()) {
			setFocused(false);
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public boolean isMouseOver(double x, double y) {
		return isActive() && x >= getX() - PAD && x < getRight() + PAD && y >= getY() - PAD - 1 && y < getY() - PAD - 1 + HEIGHT;
	}

	@Override
	public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float part) {
		int x = getX() - PAD, y = getY() - PAD - 1, width = getWidth() + 2 * PAD;
		Paint.well(new Shape(graphics), x, y, width, HEIGHT).rect(x + 1, y + HEIGHT - 2, x + width - 1, y + HEIGHT - 1, isFocused() ? Paint.AMBER : Paint.LINE).show();
		super.renderWidget(graphics, mouseX, mouseY, part);
	}
}
