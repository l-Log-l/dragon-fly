package dev.dragonfly.client.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import dev.dragonfly.client.GunView;
import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Одну клавишу игра отдаёт всем, кто на неё назначен. Пока пушка держит ношу, её клавиша — только её; о том, что клавишу отпустили, узнают все. */
@Mixin(KeyMapping.class)
abstract class KeyMappingMixin {
	@Shadow
	private int clickCount;

	@Inject(method = "set", at = @At("HEAD"), cancellable = true)
	private static void dragonfly$press(InputConstants.Key key, boolean down, CallbackInfo info) {
		if (down && GunView.get().seizes(key)) {
			GunView.TURN.setDown(true);
			info.cancel();
		}
	}

	@Inject(method = "click", at = @At("HEAD"), cancellable = true)
	private static void dragonfly$click(InputConstants.Key key, CallbackInfo info) {
		if (GunView.get().seizes(key)) {
			((KeyMappingMixin) (Object) GunView.TURN).clickCount++;
			info.cancel();
		}
	}
}
