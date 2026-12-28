package dev.dragonfly.client;

import dev.dragonfly.client.mixin.GuiAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/** Подпись над панелью: что сделает то, что у игрока в руке. Того, что там уже сказали другие, она не перебивает. */
public final class Caption {
	/** Столько тиков она гаснет, если её не подновлять. */
	private static final int FADES = 20;
	private static @Nullable Component last;

	private Caption() {
	}

	public static void say(Component text) {
		GuiAccessor gui = (GuiAccessor) Minecraft.getInstance().gui;
		if (gui.dragonfly$messageTime() > 0 && gui.dragonfly$message() != last) {
			return;
		}
		last = text;
		Minecraft.getInstance().gui.setOverlayMessage(text, false);
		gui.dragonfly$messageTime(FADES);
	}
}
