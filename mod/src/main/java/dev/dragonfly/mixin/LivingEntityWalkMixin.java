package dev.dragonfly.mixin;

import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.entity.Figure;
import dev.dragonfly.entity.Ride;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
abstract class LivingEntityWalkMixin extends Entity {
	@Shadow
	private Optional<BlockPos> lastClimbablePos;

	private LivingEntityWalkMixin(EntityType<?> type, Level level) {
		super(type, level);
	}

	@Shadow
	private boolean trapdoorUsableAsLadder(BlockPos pos, BlockState state) {
		throw new AssertionError();
	}

	@Shadow
	public abstract boolean isFallFlying();

	/** Лестницы и лианы конструкций. */
	@Inject(method = "onClimbable", at = @At("RETURN"), cancellable = true)
	private void dragonfly$climb(CallbackInfoReturnable<Boolean> result) {
		if (result.getReturnValue() || isSpectator() || isFallFlying()) {
			return;
		}
		for (Construct construct : Constructs.of(level()).near(getBoundingBox().inflate(getBbWidth() / 2))) {
			BlockPos at = Figure.cell(construct, this, 0);
			BlockState state = level().getBlockState(at);
			if (state.is(BlockTags.CLIMBABLE) || state.getBlock() instanceof TrapDoorBlock && trapdoorUsableAsLadder(at, state)) {
				lastClimbablePos = Optional.of(at);
				result.setReturnValue(true);
				return;
			}
		}
	}

	/** Голова в пакете повёрнута так, как на сервере, а у игрока конструкция чуть позади. */
	@ModifyVariable(method = "lerpHeadTo", at = @At("HEAD"), argsOnly = true)
	private float dragonfly$seenHead(float yaw) {
		return level().isClientSide() ? Ride.seen(this, yaw) : yaw;
	}
}
