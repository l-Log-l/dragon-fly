package dev.dragonfly.client.mixin;

import dev.dragonfly.client.Hearing;
import dev.dragonfly.yard.Yard;
import net.minecraft.client.renderer.LevelEventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(LevelEventHandler.class)
abstract class LevelEventHandlerMixin {
	/** Рёв дракона и визера слышно со всего мира, и он тоже идёт с какой-то стороны. */
	@ModifyVariable(method = "globalLevelEvent", at = @At("HEAD"), argsOnly = true)
	private BlockPos dragonfly$place(BlockPos pos) {
		return Yard.contains(pos) ? BlockPos.containing(Hearing.place(Vec3.atCenterOf(pos))) : pos;
	}
}
