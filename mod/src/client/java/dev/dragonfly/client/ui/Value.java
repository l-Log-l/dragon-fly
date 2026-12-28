package dev.dragonfly.client.ui;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Число над верёвкой. Нажали — на его месте вписывают точное. */
public class Value extends Control {
	public static final int HEIGHT = 12;

	private final Supplier<Component> said;
	private final BooleanSupplier own;
	private final Runnable edit;

	/** @param own сменил ли это игрок: тогда число янтарное */
	public Value(Component name, Supplier<Component> said, BooleanSupplier own, Runnable edit) {
		super(10, HEIGHT, name);
		this.said = said;
		this.own = own;
		this.edit = edit;
	}

	/** Стоит у правого края и каждый раз такой ширины, какой вышло число. */
	public void place(int right, int y) {
		setWidth(font().width(said.get()) + 7);
		setPosition(right - getWidth(), y);
	}

	@Override
	protected void paint(GuiGraphics graphics, int mouseX, int mouseY, boolean off) {
		if (!off && isHovered()) {
			new Shape(graphics).plate(getX(), getY(), getWidth(), HEIGHT, 1, Paint.LINE).show();
		}
		graphics.drawString(font(), said.get(), getX() + 4, getY() + 2, off ? Paint.MOSS : own.getAsBoolean() ? Paint.AMBER : Paint.CREAM, false);
	}

	@Override
	protected void press(double x, double y) {
		edit.run();
	}

	/** После щелчка клавиши нужны полю, которое встало на его место. */
	@Override
	public boolean shouldTakeFocusAfterInteraction() {
		return false;
	}

	@Override
	protected MutableComponent createNarrationMessage() {
		return wrapDefaultNarrationMessage(CommonComponents.optionNameValue(getMessage(), said.get()));
	}
}
