package dev.dragonfly.client.mixin;

import net.minecraft.client.gui.Gui;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Строка над панелью быстрого доступа. */
@Mixin(Gui.class)
public interface GuiAccessor {
	@Accessor("overlayMessageString")
	@Nullable
	Component dragonfly$message();

	@Accessor("overlayMessageTime")
	int dragonfly$messageTime();

	@Accessor("overlayMessageTime")
	void dragonfly$messageTime(int ticks);
}
