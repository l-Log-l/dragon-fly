package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.yard.Yard;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gameevent.vibrations.VibrationInfo;
import net.minecraft.world.level.gameevent.vibrations.VibrationSystem;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(VibrationSystem.Ticker.class)
interface VibrationTickerMixin {
	/** Соседних чанков у чанка конструкции может и не быть: ждать от них нечего. */
	@Inject(method = "areAdjacentChunksTicking", at = @At("HEAD"), cancellable = true)
	private static void dragonfly$alone(Level level, BlockPos pos, CallbackInfoReturnable<Boolean> result) {
		if (Yard.contains(pos)) {
			result.setReturnValue(level.shouldTickBlocksAt(ChunkPos.asLong(pos)));
		}
	}

	/** Искре лететь от звука к слушателю: оба места нужны одной мерой. */
	@ModifyExpressionValue(method = "method_51408", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/gameevent/vibrations/VibrationInfo;pos()Lnet/minecraft/world/phys/Vec3;"))
	private static Vec3 dragonfly$spark(Vec3 origin, VibrationSystem.Data data, VibrationSystem.User user, ServerLevel level, VibrationInfo vibration) {
		return dragonfly$beside(origin, level, user);
	}

	@ModifyExpressionValue(method = "tryReloadVibrationParticle", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/gameevent/vibrations/VibrationInfo;pos()Lnet/minecraft/world/phys/Vec3;"))
	private static Vec3 dragonfly$sparkAgain(Vec3 origin, ServerLevel level, VibrationSystem.Data data, VibrationSystem.User user) {
		return dragonfly$beside(origin, level, user);
	}

	@Unique
	private static Vec3 dragonfly$beside(Vec3 origin, ServerLevel level, VibrationSystem.User user) {
		return user.getPositionSource().getPosition(level).map(listener -> Constructs.beside(level, origin, listener)).orElse(origin);
	}
}
