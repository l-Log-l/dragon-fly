package dev.dragonfly.client.ui;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Выбор одного из нескольких: блок переезжает по жёлобу на выбранное. Не поместились в ряд — жёлоб встаёт столбцом. */
public class Choice extends Control {
	private static final int HEIGHT = 20, STEP = 18;

	private final List<Component> names;
	private final IntSupplier at;
	private final BooleanSupplier own;
	private final IntConsumer pick;
	private final Spring place = new Spring(30, 0.68);
	private boolean column;

	/** @param own сменил ли это игрок: тогда блок медный */
	public Choice(Component name, List<Component> names, IntSupplier at, BooleanSupplier own, IntConsumer pick) {
		super(100, HEIGHT, name);
		this.names = names;
		this.at = at;
		this.own = own;
		this.pick = pick;
	}

	/** Занимает всю ширину; высота — какая выйдет. */
	public int fit(int width) {
		int widest = names.stream().mapToInt(font()::width).max().orElse(0) + 12;
		column = widest * names.size() > width;
		setSize(width, column ? names.size() * STEP + 2 : HEIGHT);
		return getHeight();
	}

	/** Шаг от одного к другому, вдоль жёлоба. */
	private float step() {
		return column ? STEP : (float) getWidth() / names.size();
	}

	private int over(double x, double y) {
		return Math.clamp((int) ((column ? y - getY() : x - getX()) / step()), 0, names.size() - 1);
	}

	@Override
	protected void paint(GuiGraphics graphics, int mouseX, int mouseY, boolean off) {
		int now = at.getAsInt(), over = isHovered() ? over(mouseX, mouseY) : -1;
		float where = place.follow(now), step = step(), wide = column ? getWidth() : step;
		float x = getX() + (column ? 0 : Paint.snap(where * step)), y = getY() + (column ? Paint.snap(where * step) : 0);
		Metal metal = off ? Metal.STONE : own.getAsBoolean() ? Metal.COPPER : Metal.PATINA;
		Shape all = Paint.well(new Shape(graphics), getX(), getY() + 2, getWidth(), getHeight() - 4);
		metal.lay(all, x, y, wide, HEIGHT, 2, 3, 0, over == now).show();
		for (int i = 0; i < names.size(); i++) {
			Component name = names.get(i);
			int words = Math.min(font().width(name) - 1, (int) wide - 6);
			int left = getX() + (int) ((column ? 0 : i * step) + (wide - words) / 2), top = getY() + (column ? i * STEP : 0) + 5;
			int ink = Math.round(where) == i ? metal.ink : off ? Paint.MOSS : i == over ? Paint.CREAM : Paint.SAGE;
			graphics.drawString(font(), Paint.clip(name, words + 1), left, top, ink, false);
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
