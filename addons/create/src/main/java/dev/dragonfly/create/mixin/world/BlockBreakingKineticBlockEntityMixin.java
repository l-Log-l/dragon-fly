package dev.dragonfly.create.mixin.world;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.zurrtum.create.content.kinetics.base.BlockBreakingKineticBlockEntity;
import com.zurrtum.create.content.kinetics.base.KineticBlockEntity;
import dev.dragonfly.create.Overboard;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Бур и пила на носу корабля грызут то, во что он упёрся. */
@Mixin(value = BlockBreakingKineticBlockEntity.class, remap = false)
abstract class BlockBreakingKineticBlockEntityMixin extends KineticBlockEntity {
	@Shadow
	protected int ticksUntilNextProgress;

	@Shadow
	protected int destroyProgress;

	@Shadow
	protected int breakerId;

	@Shadow
	protected BlockPos breakingPos;

	private BlockBreakingKineticBlockEntityMixin(BlockEntityType<?> type, BlockPos pos, BlockState state) {
		super(type, pos, state);
	}

	@WrapOperation(method = "tick", at = @At(value = "INVOKE",
			target = "Lcom/zurrtum/create/content/kinetics/base/BlockBreakingKineticBlockEntity;getBreakingPos()Lnet/minecraft/core/BlockPos;"))
	private BlockPos dragonfly$overboard(BlockBreakingKineticBlockEntity self, Operation<BlockPos> original) {
		BlockPos before = breakingPos, now = Overboard.at(level, original.call(self));
		if (destroyProgress != 0 && before != null && !before.equals(now)) {
			// корабль сдвинулся: этот блок ещё цел
			level.destroyBlockProgress(breakerId, before, -1);
			destroyProgress = 0;
		}
		return now;
	}
}
