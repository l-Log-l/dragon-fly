package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.client.settings.SettingsScreen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.layouts.GridLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Наши настройки — среди настроек игры: искать их больше негде. */
@Mixin(OptionsScreen.class)
abstract class OptionsScreenMixin extends Screen {
	private OptionsScreenMixin(Component title) {
		super(title);
	}

	@Inject(method = "init", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/gui/layouts/HeaderAndFooterLayout;addToContents(Lnet/minecraft/client/gui/layouts/LayoutElement;)Lnet/minecraft/client/gui/layouts/LayoutElement;"))
	private void dragonfly$settings(CallbackInfo info, @Local GridLayout.RowHelper rows) {
		rows.addChild(Button.builder(Component.translatable("screen.dragonfly.options"), button -> minecraft.setScreen(new SettingsScreen(this))).width(308).build(), 2);
	}
}
