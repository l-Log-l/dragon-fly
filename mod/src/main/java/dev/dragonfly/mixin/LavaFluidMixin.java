package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Blaze;
import dev.dragonfly.construct.Depths;
import dev.dragonfly.yard.Yard;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.LavaFluid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LavaFluid.class)
abstract class LavaFluidMixin {
	@Unique
	private static boolean dragonfly$beside;

	/** Лава, которую везёт корабль, поджигает и причал, и соседний корабль. А лава мира корабль — в {@code Tide}. */
	@Inject(method = "randomTick", at = @At("RETURN"))
	private void dragonfly$ignitesOthers(ServerLevel level, BlockPos pos, FluidState state, RandomSource random, CallbackInfo info) {
		if (!dragonfly$beside && Yard.contains(pos) && !level.getBlockState(pos).getFluidState().isEmpty()) {
			dragonfly$beside = true;
			try {
				Blaze.beside(level, pos, cell -> state.randomTick(level, cell, random));
			} finally {
				dragonfly$beside = false;
			}
		}
	}

	/** Огонь вспыхивает в воздухе. Клетка пуста, но на её месте может быть борт, причал или сама лава. */
	@WrapOperation(method = "randomTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;isAir()Z"))
	private boolean dragonfly$free(BlockState there, Operation<Boolean> empty, @Local(argsOnly = true) ServerLevel level, @Local(ordinal = 1) BlockPos cell) {
		return empty.call(there) && Blaze.free(level, cell);
	}

	@WrapOperation(method = "randomTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;isEmptyBlock(Lnet/minecraft/core/BlockPos;)Z"))
	private boolean dragonfly$freeAbove(ServerLevel level, BlockPos cell, Operation<Boolean> empty) {
		return empty.call(level, cell) && Blaze.free(level, cell);
	}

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
