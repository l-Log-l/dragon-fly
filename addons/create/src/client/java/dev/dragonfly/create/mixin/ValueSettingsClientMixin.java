package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.client.foundation.blockEntity.ValueSettingsClient;
import dev.dragonfly.create.Gaze;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;

/** Окошко держат нажатым, пока не откроется шкала: прицел всё это время должен быть на нём. */
@Mixin(value = ValueSettingsClient.class, remap = false)
abstract class ValueSettingsClientMixin {
	@WrapMethod(method = "tick")
	private void dragonfly$aboard(Minecraft mc, Operation<Void> original) {
		Gaze.at(mc, () -> original.call(mc));
	}
}
