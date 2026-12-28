package dev.dragonfly.client.ore;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Значок, на который нажимают: без коробки, чтобы не спорить с настоящими кнопками рядом. */
public class OreGlyph extends OreControl {
	public static final int SIDE = 14;

	private final Icon icon;
	private final Runnable work;

	/** @param name его не видно, но его называет подсказка и рассказчик */
	public OreGlyph(Icon icon, Component name, Runnable work) {
		super(SIDE, SIDE, name);
		this.icon = icon;
		this.work = work;
		hint(name);
	}

	@Override
	protected void paint(GuiGraphics graphics, int mouseX, int mouseY, boolean off) {
		boolean over = !off && isHovered();
		if (over) {
			graphics.fill(getX(), getY(), getX() + SIDE, getY() + SIDE, held() ? Ore.INK : Ore.SEAM);
		}
		int wide = font().width(icon.text) - 1;
		graphics.drawString(font(), icon.text, getX() + (SIDE - wide) / 2, getY() + SIDE / 2 - 3, off ? Ore.LIP : over ? Ore.WHITE : Ore.DIM, false);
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
