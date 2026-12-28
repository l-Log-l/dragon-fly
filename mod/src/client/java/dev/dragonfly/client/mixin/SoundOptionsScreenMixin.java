package dev.dragonfly.client.mixin;

import dev.dragonfly.Tuning;
import dev.dragonfly.client.settings.Desk;
import dev.dragonfly.settings.Entry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.client.gui.screens.options.SoundOptionsScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Громкость кораблей — та же настройка, что у нас, и среди громкостей самой игры: там её ищут первым делом. */
@Mixin(SoundOptionsScreen.class)
abstract class SoundOptionsScreenMixin extends OptionsSubScreen {
	private SoundOptionsScreenMixin(Screen from, Options options, Component title) {
		super(from, options, title);
	}

	/** После всех громкостей, перед выбором устройства. */
	@Inject(method = "addOptions", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Options;soundDevice()Lnet/minecraft/client/OptionInstance;"))
	private void dragonfly$volume(CallbackInfo info) {
		Entry<Double> volume = (Entry<Double>) Tuning.VOLUME;
		list.addBig(new OptionInstance<>("screen.dragonfly.volume", OptionInstance.cachedConstantTooltip(volume.about()),
				(caption, value) -> value == 0 ? CommonComponents.optionNameValue(caption, CommonComponents.OPTION_OFF) : Component.translatable("options.percent_value", caption, Math.round(value * 100)),
				OptionInstance.UnitDouble.INSTANCE, volume.get(), value -> Desk.feel(volume, value)));
		// слышно сразу, а в файл — когда экран закрыт
		ScreenEvents.remove(this).register(screen -> Desk.choose(volume, volume.get()));
	}
}
