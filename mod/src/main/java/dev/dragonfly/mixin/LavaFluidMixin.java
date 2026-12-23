package dev.dragonfly.mixin;

import dev.dragonfly.construct.Depths;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.LavaFluid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LavaFluid.class)
abstract class LavaFluidMixin {
	/** Лава, стекая на воду в трюме, становится камнем. Игра ищет там блок воды, а его нет. */
	@Inject(method = "spreadTo", at = @At("HEAD"), cancellable = true)
	private void dragonfly$onHold(LevelAccessor level, BlockPos pos, BlockState state, Direction direction, FluidState target, CallbackInfo info) {
		FluidState there = direction == Direction.DOWN && state.isAir() ? level.getFluidState(pos) : target;
		if (Depths.lent(there) && there.is(FluidTags.WATER)) {
			level.setBlock(pos, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
			level.levelEvent(LevelEvent.LAVA_FIZZ, pos, 0);
			info.cancel();
		}
	}
}
