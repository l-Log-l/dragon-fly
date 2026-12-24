package dev.dragonfly.client.mixin;

import dev.dragonfly.client.GunView;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Грави-пушка достаёт дальше руки, поэтому её щелчки решаются раньше, чем игра посмотрит, до чего дотянулся игрок. */
@Mixin(Minecraft.class)
abstract class MinecraftMixin {
	@Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
	private void dragonfly$grab(CallbackInfo info) {
		if (GunView.get().use((Minecraft) (Object) this)) {
			info.cancel();
		}
	}

	@Inject(method = "pickBlock", at = @At("HEAD"), cancellable = true)
	private void dragonfly$pin(CallbackInfo info) {
		if (GunView.get().pin()) {
			info.cancel();
		}
	}
}
