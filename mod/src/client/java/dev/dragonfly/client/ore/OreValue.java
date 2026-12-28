package dev.dragonfly.client.ore;

import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Число над ползунком. Нажали — на его месте вписывают точное. */
public class OreValue extends OreControl {
	public static final int HEIGHT = 12;

	private final Supplier<Component> said;
	private final Runnable edit;

	public OreValue(Component name, Supplier<Component> said, Runnable edit) {
		super(10, HEIGHT, name);
		this.said = said;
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
			graphics.fill(getX(), getY(), getRight(), getBottom(), Ore.SEAM);
		}
		graphics.drawString(font(), said.get(), getX() + 4, getY() + 2, off ? Ore.DIM : Ore.WHITE, false);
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
