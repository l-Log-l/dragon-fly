package dev.dragonfly.client.ui;

import java.util.function.BooleanSupplier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Переключатель: блок с лампочкой ездит по жёлобу. Включено — лампочка горит, и жёлоб за блоком светится. */
public class Switch extends Control {
	public static final int WIDTH = 30, HEIGHT = 14;
	private static final int BLOCK = 12;

	private final BooleanSupplier on, own;
	private final Runnable flip;
	private final Spring place = new Spring(34, 0.6);

	/** @param own сменил ли это игрок: тогда блок медный */
	public Switch(Component name, BooleanSupplier on, BooleanSupplier own, Runnable flip) {
		super(WIDTH, HEIGHT, name);
		this.on = on;
		this.own = own;
		this.flip = flip;
	}

	@Override
	protected void paint(GuiGraphics graphics, int mouseX, int mouseY, boolean off) {
		boolean lit = on.getAsBoolean();
		float x = getX(), y = getY(), at = x + Paint.snap(place.follow(lit ? 1 : 0) * (WIDTH - BLOCK)), middle = at + BLOCK / 2F;
		Shape all = Paint.well(new Shape(graphics), x, y + 2, WIDTH, 9);
		if (middle - x > 7) {
			all.plate(x + 1, y + 3, middle - x, 7, 1, off ? 0xFF6E6A4C : Paint.AMBER).rect(x + 2, y + 3, middle, y + 4, off ? 0xFF85805C : 0xFFFFE7A8);
		}
		(off ? Metal.STONE : own.getAsBoolean() ? Metal.COPPER : Metal.PATINA).lay(all, at, y, BLOCK, HEIGHT, 1, 3, 0, isHovered());
		if (lit && !off) {
			all.rect(at + 3, y + 3, at + 9, y + 9, 0x50FFC65A).rect(at + 4, y + 4, at + 8, y + 8, 0xFFFFF0B8).rect(at + 4, y + 4, at + 8, y + 5, 0xFFFFFFFF);
		} else {
			all.rect(at + 4, y + 4, at + 8, y + 8, lit ? 0xFFB8AF7E : 0xFF35544A);
		}
		all.show();
	}

	@Override
	protected void press(double x, double y) {
		flip.run();
	}

	@Override
	protected MutableComponent createNarrationMessage() {
		return CommonComponents.optionNameValue(getMessage(), on.getAsBoolean() ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF);
	}
}
