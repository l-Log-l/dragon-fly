package dev.dragonfly.client.ore;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/**
 * Общее у кнопок, переключателей и ползунков: заперто или нет, подсказка, рамка вокруг выбранного с клавиатуры. Обход клавишами и рассказ
 * вслух — от самой игры.
 */
public abstract class OreControl extends AbstractWidget {
	private Supplier<@Nullable Component> lock = () -> null;
	private Supplier<@Nullable Component> hint = () -> null;

	protected OreControl(int width, int height, Component name) {
		super(0, 0, width, height, name);
	}

	/** Почему сейчас нельзя; {@code null} — можно. Запертое остаётся живым: на него наводят, чтобы узнать причину. */
	public OreControl lock(Supplier<@Nullable Component> why) {
		lock = why;
		return this;
	}

	/** Что сказать тому, кто навёл и ждёт. */
	public OreControl hint(Supplier<@Nullable Component> text) {
		hint = text;
		return this;
	}

	public OreControl hint(Component text) {
		return hint(() -> text);
	}

	protected final boolean locked() {
		return lock.get() != null;
	}

	/** Выбрано с клавиатуры. После щелчка мышью рамка ни к чему. */
	protected final boolean chosen() {
		return isFocused() && Minecraft.getInstance().getLastInputType().isKeyboard();
	}

	/** Держат ли его сейчас мышью. */
	protected final boolean held() {
		return isFocused() && Minecraft.getInstance().mouseHandler.isLeftPressed();
	}

	protected static Font font() {
		return Minecraft.getInstance().font;
	}

	@Override
	protected final void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float part) {
		Component why = lock.get();
		boolean off = why != null || !active;
		paint(graphics, mouseX, mouseY, off);
		if (chosen()) {
			Ore.ring(graphics, getX(), getY(), getWidth(), getHeight());
		}
		Component text = why != null ? why : hint.get();
		if (text != null && (isHovered() || chosen())) {
			OreHint.offer(this, text);
		}
		if (isHovered()) {
			graphics.requestCursor(off ? CursorTypes.NOT_ALLOWED : CursorTypes.POINTING_HAND);
		}
	}

	/** @param off нажать нельзя */
	protected abstract void paint(GuiGraphics graphics, int mouseX, int mouseY, boolean off);

	/** Нажали здесь. */
	protected abstract void press(double x, double y);

	/** Клавиша, пока он выбран; пробел и Enter — как щелчок посередине. */
	protected boolean key(KeyEvent event) {
		if (event.isSelection()) {
			playDownSound(Minecraft.getInstance().getSoundManager());
			press(getX() + getWidth() / 2.0, getY() + getHeight() / 2.0);
			return true;
		}
		return false;
	}

	@Override
	public final void onClick(MouseButtonEvent event, boolean twice) {
		if (locked()) {
			OreHint.now(this);
		} else {
			press(event.x(), event.y());
		}
	}

	@Override
	public final boolean keyPressed(KeyEvent event) {
		if (!isActive() || !isFocused()) {
			return false;
		}
		if (!locked()) {
			return key(event);
		}
		if (event.isSelection()) {
			OreHint.now(this);
			return true;
		}
		return false;
	}

	@Override
	public void playDownSound(SoundManager sounds) {
		if (!locked()) {
			super.playDownSound(sounds);
		}
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
		output.add(NarratedElementType.TITLE, createNarrationMessage());
		Component text = locked() ? lock.get() : hint.get();
		if (text != null) {
			output.add(NarratedElementType.HINT, text);
		}
	}
}
