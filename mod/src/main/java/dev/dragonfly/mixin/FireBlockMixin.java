package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Blaze;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FireBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FireBlock.class)
abstract class FireBlockMixin {
	@Shadow
	private void checkBurnOut(Level level, BlockPos pos, int chance, RandomSource random, int age) {
		throw new AssertionError();
	}

	@Shadow
	private int getIgniteOdds(LevelReader level, BlockPos pos) {
		throw new AssertionError();
	}

	@Shadow
	private BlockState getStateWithAge(LevelReader level, BlockPos pos, int age) {
		throw new AssertionError();
	}

	@Shadow
	protected abstract boolean isNearRain(Level level, BlockPos pos);

	@Shadow
	protected abstract boolean canBurn(BlockState state);

	/** Дрова у огня бывают и чужие: пока у костра на берегу стоит деревянный борт, он не гаснет. */
	@ModifyReturnValue(method = "isValidFireLocation", at = @At("RETURN"))
	private boolean dragonfly$fed(boolean fed, BlockGetter getter, BlockPos pos) {
		return fed || getter instanceof Level level && Blaze.fed(level, pos, this::canBurn);
	}

	/** Своих соседей огонь обходит сам. Соседей в чужих клетках — берег, корабль у причала — он обходит здесь, по тем же правилам. */
	@Inject(method = "tick", at = @At(value = "NEW", target = "()Lnet/minecraft/core/BlockPos$MutableBlockPos;"))
	private void dragonfly$leaps(BlockState state, ServerLevel level, BlockPos pos, RandomSource random, CallbackInfo info, @Local(ordinal = 1) boolean damp) {
		int age = state.getValue(FireBlock.AGE);
		Blaze.leap(level, pos, (cell, chance) -> checkBurnOut(level, cell, damp ? chance - 50 : chance, random, age), (cell, rate) -> {
			int food = getIgniteOdds(level, cell);
			if (food > 0 && Blaze.free(level, cell)) {
				int odds = (food + 40 + level.getDifficulty().getId() * 7) / (age + 30) / (damp ? 2 : 1);
				if (odds > 0 && random.nextInt(rate) <= odds && (!level.isRaining() || !isNearRain(level, cell))) {
					level.setBlock(cell, getStateWithAge(level, cell, Math.min(15, age + random.nextInt(5) / 4)), Block.UPDATE_ALL);
				}
			}
		});
	}
}
