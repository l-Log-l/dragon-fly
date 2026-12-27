package dev.dragonfly.client.sodium.mixin;

import dev.dragonfly.yard.Yard;
import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Чанков двора Sodium не видит: их рисуют конструкции. */
@Mixin(value = ChunkTracker.class, remap = false)
abstract class ChunkTrackerMixin {
	@Inject(method = {"onChunkStatusAdded", "onChunkStatusRemoved"}, at = @At("HEAD"), cancellable = true)
	private void dragonfly$yardIsNotAround(int x, int z, int flags, CallbackInfo call) {
		if (Yard.containsChunk(x)) {
			call.cancel();
		}
	}
}
