package dev.dragonfly.client.ore;

import java.util.function.BooleanSupplier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.Util;

/** Переключатель: зелёная половина с чертой, серая с кружком и бегунок, который перескакивает с одной на другую. */
public class OreSwitch extends OreControl {
	public static final int WIDTH = 29, HEIGHT = 14;
	private static final int KNOB = 14, TRACK = 12;
	private static final float FLIP = 140;

	private final BooleanSupplier on;
	private final Runnable flip;
	/** Где бегунок был, когда его тронули, и когда это случилось. */
	private boolean was;
	private float from;
	private long since;

	public OreSwitch(Component name, BooleanSupplier on, Runnable flip) {
		super(WIDTH, HEIGHT, name);
		this.on = on;
		this.flip = flip;
		was = on.getAsBoolean();
		from = was ? 1 : 0;
	}

	/** Место бегунка от 0 до 1: чуть перелетает и возвращается. */
	private float place() {
		float to = was ? 1 : 0, time = Math.min(1, (Util.getMillis() - since) / FLIP), back = time - 1;
		return from + (to - from) * (1 + 2.4F * back * back * back + 1.4F * back * back);
	}

	@Override
	protected void paint(GuiGraphics graphics, int mouseX, int mouseY, boolean off) {
		if (on.getAsBoolean() != was) {
			from = place();
			was = !was;
			since = Util.getMillis();
		}
		// половины заходят друг на друга на рамку: бегунок закрывает одну целиком, а от другой не отнимает ничего
		int x = getX(), y = getY() + HEIGHT - TRACK, half = WIDTH / 2 + 1;
		Ore.strip(graphics, x, y, half, TRACK, Ore.GREEN, off);
		Ore.strip(graphics, x + WIDTH - half, y, half, TRACK, Ore.FAINT, off);
		int ink = off ? Ore.FAINT : Ore.WHITE;
		graphics.drawString(font(), Icon.ON.text, x + 6, y + 3, ink, false);
		graphics.drawString(font(), Icon.OFF.text, x + WIDTH - 10, y + 3, off ? Ore.FAINT : Ore.INK, false);
		int knob = x + Math.round(place() * (WIDTH - KNOB));
		Ore.button(graphics, knob, getY(), KNOB, KNOB, off ? Ore.Skin.OFF : Ore.Skin.LIGHT, isHovered(), false);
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
