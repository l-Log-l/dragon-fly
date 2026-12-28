package dev.dragonfly.client.ui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Значок, на который нажимают: без толщины, чтобы не спорить с настоящими кнопками рядом. */
public class Glyph extends Control {
	public static final int SIDE = 14;

	private final Icon icon;
	private final Runnable work;

	/** @param name его не видно, но его называет подсказка и рассказчик */
	public Glyph(Icon icon, Component name, Runnable work) {
		super(SIDE, SIDE, name);
		this.icon = icon;
		this.work = work;
		hint(name);
	}

	@Override
	protected void paint(GuiGraphics graphics, int mouseX, int mouseY, boolean off) {
		boolean over = !off && isHovered();
		if (over) {
			new Shape(graphics).plate(getX(), getY(), SIDE, SIDE, 1, held() ? Paint.DEEP : Paint.LINE).show();
		}
		int wide = font().width(icon.text) - 1;
		graphics.drawString(font(), icon.text, getX() + (SIDE - wide) / 2, getY() + SIDE / 2 - 3, off ? Paint.LINE : over ? Paint.CREAM : Paint.SAGE, false);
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
