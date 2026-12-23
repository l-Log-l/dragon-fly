package dev.dragonfly.client.mixin;

import dev.dragonfly.client.render.Lean;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
abstract class CameraMixin {
	@Shadow
	@Final
	private Quaternionf rotation;
	@Shadow
	@Final
	private Vector3f forwards;
	@Shadow
	@Final
	private Vector3f up;
	@Shadow
	@Final
	private Vector3f left;

	/** Спящий на корабле качается вместе с кроватью. */
	@Inject(method = "setup", at = @At(value = "INVOKE", ordinal = 3, shift = At.Shift.AFTER, target = "Lnet/minecraft/client/Camera;setRotation(FF)V"))
	private void dragonfly$rock(Level level, Entity entity, boolean detached, boolean mirror, float part, CallbackInfo info) {
		Quaternionf turn = Lean.of(entity);
		if (turn != null) {
			rotation.premul(turn);
			turn.transform(forwards);
			turn.transform(up);
			turn.transform(left);
		}
	}
}
