package dev.dragonfly.client.ore;

import java.util.function.BooleanSupplier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;

/** Раздел в левом столбце: предмет вместо значка и имя. Открытый — светлее и в рамке. */
public class OreTab extends OreControl {
	public static final int HEIGHT = 24;

	private final ItemStack icon;
	private final BooleanSupplier open;
	private final Runnable work;

	public OreTab(Component name, ItemStack icon, BooleanSupplier open, Runnable work) {
		super(100, HEIGHT, name);
		this.icon = icon;
		this.open = open;
		this.work = work;
	}

	@Override
	protected void paint(GuiGraphics graphics, int mouseX, int mouseY, boolean off) {
		int x = getX(), y = getY(), right = getRight(), bottom = getBottom();
		boolean now = open.getAsBoolean();
		graphics.fill(x, y, right, bottom, now ? Ore.SLAB : isHovered() ? 0xFF3D3E3F : Ore.FLOOR);
		graphics.fill(x, bottom - 1, right, bottom, Ore.INK);
		if (now) {
			graphics.renderOutline(x, y, right - x, bottom - y - 1, Ore.LIP);
			graphics.fill(x, y, x + 2, bottom - 1, Ore.WHITE);
		}
		graphics.renderFakeItem(icon, x + 8, y + 3);
		graphics.drawString(font(), OreButton.clip(getMessage(), right - x - 34), x + 30, y + 8, now || isHovered() ? Ore.WHITE : Ore.PALE, false);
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
