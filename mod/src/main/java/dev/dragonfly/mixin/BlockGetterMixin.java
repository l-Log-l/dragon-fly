package dev.dragonfly.mixin;

import dev.dragonfly.construct.Sight;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipBlockStateContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockGetter.class)
interface BlockGetterMixin {
	/** Любой луч игры и модов — прицел, взгляд моба, полёт стрелы, взрыв — видит и блоки конструкций. */
	@Inject(method = "clip", at = @At("HEAD"), cancellable = true)
	private void dragonfly$constructs(ClipContext ray, CallbackInfoReturnable<BlockHitResult> result) {
		if (this instanceof Level level && !(ray instanceof Sight.Plain)) {
			BlockHitResult hit = Sight.clip(level, ray);
			if (hit != null) {
				result.setReturnValue(hit);
			}
		}
	}

	/** Нет ли на прямой такого блока: шерсть глушит звук, на чьём бы борту она ни лежала. */
	@Inject(method = "isBlockInLine", at = @At("HEAD"), cancellable = true)
	private void dragonfly$among(ClipBlockStateContext line, CallbackInfoReturnable<BlockHitResult> result) {
		if (this instanceof Level level && !(line instanceof Sight.Line)) {
			BlockHitResult hit = Sight.among(level, line);
			if (hit != null) {
				result.setReturnValue(hit);
			}
		}
	}
}
