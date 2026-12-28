package dev.dragonfly.client.ui;

import java.util.List;
import java.util.function.BooleanSupplier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;

/** Раздел в левом столбце: предмет вместо значка и имя. Подложку под открытым рисует сам столбец: она ездит от раздела к разделу. */
public class Tab extends Control {
	public static final int HEIGHT = 26;

	private final ItemStack icon;
	private final BooleanSupplier open;
	private final Runnable work;
	private final Spring lift = new Spring(40, 0.4);

	public Tab(Component name, ItemStack icon, BooleanSupplier open, Runnable work) {
		super(100, HEIGHT, name);
		this.icon = icon;
		this.open = open;
		this.work = work;
	}

	@Override
	protected void paint(GuiGraphics graphics, int mouseX, int mouseY, boolean off) {
		boolean now = open.getAsBoolean(), over = isHovered();
		if (over && !now) {
			new Shape(graphics).plate(getX(), getY(), getWidth(), HEIGHT, 2, 0x5024483F).show();
		}
		graphics.pose().pushMatrix();
		graphics.pose().translate(0, Paint.snap(lift.follow(now || over ? -1 : 0)));
		graphics.renderFakeItem(icon, getX() + 9, getY() + 5);
		graphics.pose().popMatrix();
		// длинное имя — в две строки; больше сюда не встанет, и третья пропадает
		List<FormattedCharSequence> lines = font().split(getMessage(), getWidth() - 32);
		int shown = Math.min(lines.size(), 2);
		for (int i = 0; i < shown; i++) {
			graphics.drawString(font(), lines.get(i), getX() + 30, getY() + 14 - 5 * shown + Paint.STEP * i, now || over ? Paint.CREAM : Paint.SAGE, false);
		}
	}

	@Override
	protected void press(double x, double y) {
		work.run();
	}

	@Override
	protected MutableComponent createNarrationMessage() {
		return Component.translatable("gui.narrate.tab", getMessage());
	}
}
