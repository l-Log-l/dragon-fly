package dev.dragonfly.mixin;

import dev.dragonfly.yard.Yard;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkPos.class)
abstract class ChunkPosMixin {
	@Shadow
	@Final
	public int x;

	/**
	 * По этому расстоянию игра решает, какие чанки послать игроку раньше. От мира до двора оно не помещается в {@code int} и
	 * ничего не значит: чанки конструкций идут первыми.
	 */
	@Inject(method = "distanceSquared(II)I", at = @At("HEAD"), cancellable = true)
	private void dragonfly$yardFirst(int otherX, int otherZ, CallbackInfoReturnable<Integer> result) {
		if (Yard.containsChunk(otherX) != Yard.containsChunk(x)) {
			result.setReturnValue(0);
		}
	}
}
