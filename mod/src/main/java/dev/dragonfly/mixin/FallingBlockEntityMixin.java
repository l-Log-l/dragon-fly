package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Depths;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.entity.Visit;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ConcretePowderBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FallingBlockEntity.class)
abstract class FallingBlockEntityMixin extends Entity {
	@Shadow
	private BlockState blockState;
	@Unique
	private @Nullable Visit dragonfly$landing;

	private FallingBlockEntityMixin(EntityType<?> type, Level level) {
		super(type, level);
	}

	/**
	 * Песок, упавший на палубу, и сухой бетон, упавший в воду отсека, становятся блоками конструкции, а не мира: остаток тика они
	 * проводят во дворе.
	 */
	@Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/item/FallingBlockEntity;handlePortal()V", shift = At.Shift.AFTER))
	private void dragonfly$land(CallbackInfo info) {
		Ride ride = Ride.of(this);
		Construct construct = ride != null && onGround() && ride.onConstruct() ? Constructs.of(level()).get(ride.footing().body) : null;
		if (construct == null && blockState.getBlock() instanceof ConcretePowderBlock) {
			construct = Depths.owner(Depths.at(level(), blockPosition(), getX(), getY(), getZ(), level().getFluidState(blockPosition())));
		}
		if (construct != null) {
			dragonfly$landing = Visit.stand(this, construct);
		}
	}

	/** Есть ли на что лечь. */
	@WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;below()Lnet/minecraft/core/BlockPos;"))
	private BlockPos dragonfly$under(BlockPos pos, Operation<BlockPos> original) {
		return Constructs.under(level(), pos);
	}

	/** Попал ли сухой бетон в воду. */
	@WrapOperation(method = "tick", at = @At(value = "INVOKE", ordinal = 0,
			target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
	private FluidState dragonfly$inWater(Level level, BlockPos pos, Operation<FluidState> original) {
		return Depths.at(level, pos, getX(), getY(), getZ(), original.call(level, pos));
	}

	@WrapMethod(method = "tick")
	private void dragonfly$back(Operation<Void> original) {
		try {
			original.call();
		} finally {
			if (dragonfly$landing != null) {
				dragonfly$landing.close();
				dragonfly$landing = null;
			}
		}
	}
}
