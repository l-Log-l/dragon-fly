package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.construct.Bilge;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.BucketPickup;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.BlockHitResult;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Ведром вычерпывают трюм и льют воду обратно. */
@Mixin(BucketItem.class)
abstract class BucketItemMixin {
	@Shadow
	@Final
	private Fluid content;

	@Shadow
	protected abstract void playEmptySound(@Nullable LivingEntity user, LevelAccessor level, BlockPos pos);

	@WrapOperation(method = "use", at = @At(value = "INVOKE", ordinal = 0,
			target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
	private BlockState dragonfly$seen(Level level, BlockPos pos, Operation<BlockState> original) {
		return Bilge.seen(level, pos, original.call(level, pos));
	}

	@WrapOperation(method = "use", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/block/BucketPickup;pickupBlock(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Lnet/minecraft/world/item/ItemStack;"))
	private ItemStack dragonfly$scoop(BucketPickup block, LivingEntity user, LevelAccessor world, BlockPos pos, BlockState state, Operation<ItemStack> original) {
		return world instanceof Level level && Bilge.holds(level, pos) ? Bilge.scoop(level, pos) : original.call(block, user, world, pos, state);
	}

	@Inject(method = "emptyContents", at = @At("HEAD"), cancellable = true)
	private void dragonfly$pour(@Nullable LivingEntity user, Level level, BlockPos pos, @Nullable BlockHitResult hit, CallbackInfoReturnable<Boolean> result) {
		if (Bilge.empty(level, pos, content)) {
			playEmptySound(user, level, pos);
			result.setReturnValue(true);
		}
	}
}
