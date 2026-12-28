package dev.dragonfly.client.mixin;

import dev.dragonfly.client.GunView;
import dev.dragonfly.client.rope.RopeHands;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Грави-пушка достаёт дальше руки, а верёвки игра под прицелом не видит, поэтому их щелчки решаются раньше, чем игра посмотрит, до чего дотянулся игрок. */
@Mixin(Minecraft.class)
abstract class MinecraftMixin {
	@Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
	private void dragonfly$grab(CallbackInfo info) {
		Minecraft client = (Minecraft) (Object) this;
		if (GunView.get().use(client) || RopeHands.get().use(client)) {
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
