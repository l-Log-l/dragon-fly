package dev.dragonfly.mixin;

import dev.dragonfly.yard.Yard;
import net.minecraft.world.level.border.WorldBorder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Граница мира двора не касается: там блоки, а не места. */
@Mixin(WorldBorder.class)
abstract class WorldBorderMixin {
	@Inject(method = "isWithinBounds(DDD)Z", at = @At("HEAD"), cancellable = true)
	private void dragonfly$yardIsInside(double x, double z, double margin, CallbackInfoReturnable<Boolean> result) {
		if (Yard.contains(x)) {
			result.setReturnValue(true);
		}
	}

	@Inject(method = "getDistanceToBorder(DD)D", at = @At("HEAD"), cancellable = true)
	private void dragonfly$yardIsFarFromBorder(double x, double z, CallbackInfoReturnable<Double> result) {
		if (Yard.contains(x)) {
			result.setReturnValue(1e7);
		}
	}
}
