package dev.dragonfly.bench.mixin;

import dev.dragonfly.bench.Bench;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
abstract class MinecraftServerMixin {
	@Inject(method = "waitUntilNextTick", at = @At("HEAD"))
	private void bench$rests(CallbackInfo info) {
		Bench.rests((MinecraftServer) (Object) this);
	}

	@Inject(method = "waitUntilNextTick", at = @At("RETURN"))
	private void bench$wakes(CallbackInfo info) {
		Bench.wakes();
	}
}
