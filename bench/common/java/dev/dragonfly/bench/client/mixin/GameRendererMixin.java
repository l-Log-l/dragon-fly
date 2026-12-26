package dev.dragonfly.bench.client.mixin;

import dev.dragonfly.bench.client.BenchClient;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
	@Inject(method = "render", at = @At("TAIL"))
	private void bench$frame(CallbackInfo info) {
		BenchClient.frame();
	}
}
