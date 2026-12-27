package dev.dragonfly.client.sodium.mixin;

import dev.dragonfly.yard.Yard;
import net.caffeinemc.mods.sodium.client.world.LevelSlice;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ColorResolver;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = LevelSlice.class, remap = false)
abstract class LevelSliceMixin {
	@Shadow
	@Final
	private ClientLevel level;

	/** Трава и вода на борту — цвета того места, где корабль: у двора своего биома нет. Второе имя — то же самое, но в готовой игре. */
	@Inject(method = {"getBlockTint", "method_23752"}, at = @At("HEAD"), cancellable = true)
	private void dragonfly$tint(BlockPos pos, ColorResolver kind, CallbackInfoReturnable<Integer> result) {
		if (Yard.contains(pos)) {
			result.setReturnValue(level.getBlockTint(pos, kind));
		}
	}
}
