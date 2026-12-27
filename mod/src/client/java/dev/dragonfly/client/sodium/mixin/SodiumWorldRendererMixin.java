package dev.dragonfly.client.sodium.mixin;

import dev.dragonfly.client.light.Shine;
import dev.dragonfly.client.render.ConstructRenderer;
import dev.dragonfly.yard.Yard;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.minecraft.client.multiplayer.ClientLevel;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = SodiumWorldRenderer.class, remap = false)
abstract class SodiumWorldRendererMixin {
	@Shadow
	private @Nullable ClientLevel level;

	/** Сюда сходится всё, что говорит «этот кусок мира устарел»: у игры Sodium эти двери закрыл. */
	@Inject(method = "scheduleRebuildForChunk", at = @At("HEAD"), cancellable = true)
	private void dragonfly$dirtyYard(int x, int y, int z, boolean byPlayer, CallbackInfo call) {
		if (Yard.containsChunk(x)) {
			if (level != null) {
				ConstructRenderer.get().dirty(level, x, y, z, byPlayer);
			}
			call.cancel();
		} else {
			Shine.changed(x, y, z);
		}
	}

	/** Рамка на борту стоит во дворе, а его Sodium не рисует: видно ли её, решает пирамида взгляда. */
	@Inject(method = "isBoxVisible", at = @At("HEAD"), cancellable = true)
	private void dragonfly$yardIsVisible(double lowX, double lowY, double lowZ, double highX, double highY, double highZ, CallbackInfoReturnable<Boolean> result) {
		if (Yard.contains(lowX)) {
			result.setReturnValue(true);
		}
	}
}
