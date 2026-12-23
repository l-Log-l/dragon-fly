package dev.dragonfly.mixin;

import dev.dragonfly.construct.ServerConstructs;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.storage.SectionStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SectionStorage.class)
abstract class SectionStorageMixin {
	@Shadow
	@Final
	protected LevelHeightAccessor levelHeightAccessor;

	/** На нетронутом месте двора читать нечего. */
	@Inject(method = "tryRead", at = @At("HEAD"), cancellable = true)
	private void dragonfly$untouched(ChunkPos pos, CallbackInfoReturnable<CompletableFuture<Optional<?>>> result) {
		if (levelHeightAccessor instanceof ServerLevel level && ServerConstructs.untouched(level, pos)) {
			result.setReturnValue(CompletableFuture.completedFuture(Optional.empty()));
		}
	}
}
