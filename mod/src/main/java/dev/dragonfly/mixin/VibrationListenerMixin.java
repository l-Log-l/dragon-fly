package dev.dragonfly.mixin;

import dev.dragonfly.construct.Constructs;
import dev.dragonfly.yard.Yard;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.gameevent.vibrations.VibrationSystem;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(VibrationSystem.Listener.class)
abstract class VibrationListenerMixin {
	/** На датчик корабля наступили: сам он во дворе, а нога в мире. Датчику место ноги тоже нужно во дворе. */
	@ModifyVariable(method = "scheduleVibration", at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private Vec3 dragonfly$beside(Vec3 origin, ServerLevel level, VibrationSystem.Data data, Holder<GameEvent> event, GameEvent.Context context, Vec3 same, Vec3 listener) {
		return Yard.contains(listener.x) ? Constructs.beside(level, origin, listener) : origin;
	}
}
