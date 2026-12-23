package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.fog.environment.AtmosphericFogEnvironment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(AtmosphericFogEnvironment.class)
abstract class AtmosphericFogEnvironmentMixin {
	/** В каюте тумана от дождя нет, как и в доме. */
	@ModifyExpressionValue(method = "updateRainFogState", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/lighting/LayerLightEventListener;getLightValue(Lnet/minecraft/core/BlockPos;)I"))
	private int dragonfly$indoors(int sky, @Local(argsOnly = true) Camera camera, @Local(argsOnly = true) ClientLevel level) {
		return Math.min(sky, LightTexture.sky(LevelRenderer.getLightColor(level, camera.blockPosition())));
	}
}
