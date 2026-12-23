package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.yard.Yard;
import net.minecraft.server.level.ChunkGenerationTask;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Чанк двора всегда загружается и никогда не генерируется, поэтому соседи ему не нужны. */
@Mixin(ChunkGenerationTask.class)
abstract class ChunkGenerationTaskMixin {
	@Shadow
	@Final
	private ChunkPos pos;

	@ModifyExpressionValue(method = "create", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/status/ChunkStep;getAccumulatedRadiusOf(Lnet/minecraft/world/level/chunk/status/ChunkStatus;)I"))
	private static int dragonfly$alone(int radius, @Local(argsOnly = true) ChunkPos pos) {
		return Yard.containsChunk(pos.x) ? 0 : radius;
	}

	@ModifyReturnValue(method = "getRadiusForLayer", at = @At("RETURN"))
	private int dragonfly$aloneInLayer(int radius) {
		return Yard.containsChunk(pos.x) ? 0 : radius;
	}

	@Inject(method = "canLoadWithoutGeneration", at = @At("HEAD"), cancellable = true)
	private void dragonfly$neverGenerated(CallbackInfoReturnable<Boolean> result) {
		if (Yard.containsChunk(pos.x)) {
			result.setReturnValue(true);
		}
	}
}
