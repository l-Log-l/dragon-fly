package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.client.render.Lean;
import dev.dragonfly.construct.Depths;
import dev.dragonfly.entity.Figure;
import net.minecraft.client.Camera;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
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
	@Shadow
	private Level level;
	@Shadow
	private Vec3 position;
	@Shadow
	private float eyeHeight;
	@Shadow
	private float eyeHeightOld;

	@Shadow
	protected abstract void setPosition(Vec3 position);

	/** У стены, нависшей над накренённой палубой, глаза перед ней, а не внутри. */
	@Inject(method = "setup", at = @At(value = "INVOKE", shift = At.Shift.AFTER, target = "Lnet/minecraft/client/Camera;setPosition(DDD)V"))
	private void dragonfly$eyes(Level level, Entity entity, boolean detached, boolean mirror, float part, CallbackInfo info) {
		Vec3 eye = Figure.eyes(entity, position, Mth.lerp(part, eyeHeightOld, eyeHeight));
		if (eye != position) {
			setPosition(eye);
		}
	}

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

	// в сухом трюме глаз не под водой, хотя вокруг море, а в затопленном отсеке — под водой, хотя для мира там воздух

	@ModifyExpressionValue(method = "getFluidInCamera", at = @At(value = "INVOKE", ordinal = 0,
			target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
	private FluidState dragonfly$atEye(FluidState world) {
		return Depths.at(level, BlockPos.containing(position), position.x, position.y, position.z, world);
	}

	/** Лаву игра ищет ещё и у краёв экрана: они чуть ближе к ней, чем сам глаз. */
	@ModifyExpressionValue(method = "getFluidInCamera", at = @At(value = "INVOKE", ordinal = 1,
			target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
	private FluidState dragonfly$atEdge(FluidState world, @Local BlockPos cell, @Local(ordinal = 1) Vec3 at) {
		return Depths.at(level, cell, at.x, at.y, at.z, world);
	}
}
