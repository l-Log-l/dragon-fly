package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.dragonfly.client.Glimpse;
import dev.dragonfly.client.Quakes;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	@WrapMethod(method = "render")
	private void dragonfly$glimpse(DeltaTracker time, boolean renderLevel, Operation<Void> original) {
		if (minecraft.level == null || !renderLevel) {
			original.call(time, renderLevel);
			return;
		}
		try (Glimpse ignored = new Glimpse(minecraft.level, time.getGameTimeDeltaPartialTick(false))) {
			original.call(time, renderLevel);
		}
	}

	/** Там же, где игра наклоняет взгляд от урона: поворачиваются и мир, и рука. */
	@Inject(method = "bobHurt", at = @At("HEAD"))
	private void dragonfly$quake(PoseStack stack, float partial, CallbackInfo info) {
		Quakes.get().turn(stack);
	}
}
