package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Sky;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockAndTintGetter.class)
interface BlockAndTintGetterMixin {
	/** В каюте неба не видно, а с палубы видно: по этому игра решает, прилетят ли фантомы и сработает ли громоотвод. */
	@Inject(method = "canSeeSky", at = @At("HEAD"), cancellable = true)
	private void dragonfly$sky(BlockPos pos, CallbackInfoReturnable<Boolean> result) {
		if (this instanceof Level level && !Sky.plain(level, pos)) {
			result.setReturnValue(Sky.open(level, pos));
		}
	}

	@ModifyReturnValue(method = "getBrightness", at = @At("RETURN"))
	private int dragonfly$light(int light, LightLayer layer, BlockPos pos) {
		return this instanceof Level level ? Constructs.of(level).brightness(layer, pos, light) : light;
	}

	@ModifyReturnValue(method = "getRawBrightness", at = @At("RETURN"))
	private int dragonfly$light(int light, BlockPos pos, int darkening) {
		return this instanceof Level level ? Constructs.of(level).brightness(pos, darkening, light) : light;
	}
}
