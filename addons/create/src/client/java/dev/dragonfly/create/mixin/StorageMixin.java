package dev.dragonfly.create.mixin;

import com.zurrtum.create.client.flywheel.impl.visualization.storage.Storage;
import dev.dragonfly.create.Decks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Корабли, на которых есть что рисовать, живут столько же, сколько нарисованное. */
@Mixin(value = Storage.class, remap = false)
abstract class StorageMixin implements Decks.Holder {
	@Unique
	private final Decks dragonfly$decks = new Decks();

	@Override
	public Decks dragonfly$decks() {
		return dragonfly$decks;
	}

	@Inject(method = "remove", at = @At("RETURN"))
	private void dragonfly$gone(Object machine, CallbackInfo call) {
		dragonfly$decks.remove(machine);
	}

	@Inject(method = "recreateAll", at = @At("HEAD"))
	private void dragonfly$anew(CallbackInfo call) {
		dragonfly$decks.clear();
	}

	@Inject(method = "invalidate", at = @At("TAIL"))
	private void dragonfly$over(CallbackInfo call) {
		dragonfly$decks.clear();
	}
}
