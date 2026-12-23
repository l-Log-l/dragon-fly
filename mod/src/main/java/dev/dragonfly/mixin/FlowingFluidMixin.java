package dev.dragonfly.mixin;

import dev.dragonfly.construct.Bilge;
import dev.dragonfly.yard.Yard;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FlowingFluid.class)
abstract class FlowingFluidMixin {
	@Inject(method = "spreadTo", at = @At("HEAD"), cancellable = true)
	private void dragonfly$offDeck(LevelAccessor world, BlockPos pos, BlockState state, Direction direction, FluidState target, CallbackInfo info) {
		if (Yard.contains(pos) && world instanceof Level level && !Bilge.flows(level, pos)) {
			info.cancel();
		}
	}
}
