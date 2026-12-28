package dev.dragonfly.client.ore;

import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Ползунок с делениями. Тянут — говорит, на каком он делении; отпустили — говорит и это: общие для всех настройки уходят на сервер только тогда. */
public class OreSlider extends OreControl {
	public static final int HEIGHT = 14;
	private static final int KNOB = 14, TRACK = 4;

	private final int last;
	private final DoubleSupplier at;
	private final IntConsumer drag;
	private final Runnable let;
	private final Supplier<Component> said;
	private boolean dragging;

	/**
	 * @param last номер последнего деления, первое — нулевое
	 * @param at где бегунок сейчас; вписанное от руки бывает и между делений
	 * @param said что выбрано, словами: для рассказчика
	 */
	public OreSlider(Component name, int last, DoubleSupplier at, IntConsumer drag, Runnable let, Supplier<Component> said) {
		super(100, HEIGHT, name);
		this.last = Math.max(last, 1);
		this.at = at;
		this.drag = drag;
		this.let = let;
		this.said = said;
	}

	/** Тянут ли его прямо сейчас. */
	public boolean dragging() {
		return dragging;
	}

	@Override
	protected void paint(GuiGraphics graphics, int mouseX, int mouseY, boolean off) {
		int room = getWidth() - KNOB, knob = (int) Math.round(at.getAsDouble() / last * room), y = getY() + (HEIGHT - TRACK) / 2;
		Ore.strip(graphics, getX(), y, getWidth(), TRACK, Ore.DIM, off);
		if (knob > 0 && !off) {
			Ore.strip(graphics, getX(), y, knob + KNOB / 2, TRACK, Ore.GREEN, false);
		}
		Ore.button(graphics, getX() + knob, getY(), KNOB, KNOB, off ? Ore.Skin.OFF : Ore.Skin.LIGHT, isHovered() || dragging, false);
	}

	private void pull(double x) {
		int room = getWidth() - KNOB;
		drag.accept(Math.clamp(Math.round((x - getX() - KNOB / 2.0) / room * last), 0, last));
	}

	@Override
	protected void press(double x, double y) {
		dragging = true;
		pull(x);
	}

	@Override
	protected void onDrag(MouseButtonEvent event, double dx, double dy) {
		if (dragging) {
			pull(event.x());
		}
	}

	@Override
	public void onRelease(MouseButtonEvent event) {
		if (dragging) {
			dragging = false;
			let.run();
		}
	}

	/** Влево и вправо — на двадцатую часть, с Shift — на одно деление. */
	@Override
	protected boolean key(KeyEvent event) {
		int way = event.isRight() ? 1 : event.isLeft() ? -1 : 0;
		if (way == 0) {
			return event.isSelection();
		}
		double now = at.getAsDouble();
		int step = event.hasShiftDown() ? 1 : Math.max(1, Math.round(last / 20F)), to = (int) (way > 0 ? Math.floor(now + step + 1e-6) : Math.ceil(now - step - 1e-6));
		drag.accept(Math.clamp(to, 0, last));
		let.run();
		return true;
	}

	@Override
	protected MutableComponent createNarrationMessage() {
		return Component.translatable("gui.narrate.slider", CommonComponents.optionNameValue(getMessage(), said.get()));
	}
}
