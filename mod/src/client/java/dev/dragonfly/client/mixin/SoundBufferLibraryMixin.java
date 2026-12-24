package dev.dragonfly.client.mixin;

import com.mojang.blaze3d.audio.SoundBuffer;
import dev.dragonfly.client.sound.Studio;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Собранные звуки игра находит там же, где записи из файлов. */
@Mixin(SoundBufferLibrary.class)
abstract class SoundBufferLibraryMixin {
	@Inject(method = "getCompleteBuffer", at = @At("HEAD"), cancellable = true)
	private void dragonfly$made(Identifier location, CallbackInfoReturnable<CompletableFuture<SoundBuffer>> info) {
		CompletableFuture<SoundBuffer> made = Studio.get().made(location);
		if (made != null) {
			info.setReturnValue(made);
		}
	}

	@Inject(method = "clear", at = @At("HEAD"))
	private void dragonfly$forget(CallbackInfo info) {
		Studio.get().forget();
	}
}
