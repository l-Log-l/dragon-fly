package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.construct.Bilge;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.BucketPickup;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Раздатчик с пустыми вёдрами откачивает трюм: из него выходит готовая помпа. */
@Mixin(targets = "net.minecraft.core.dispenser.DispenseItemBehavior$5")
abstract class EmptyBucketDispenseMixin {
	@WrapOperation(method = "execute", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/LevelAccessor;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
	private BlockState dragonfly$seen(LevelAccessor world, BlockPos pos, Operation<BlockState> original) {
		BlockState own = original.call(world, pos);
		return world instanceof Level level ? Bilge.seen(level, pos, own) : own;
	}

	@WrapOperation(method = "execute", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/block/BucketPickup;pickupBlock(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Lnet/minecraft/world/item/ItemStack;"))
	private ItemStack dragonfly$scoop(BucketPickup block, LivingEntity user, LevelAccessor world, BlockPos pos, BlockState state, Operation<ItemStack> original) {
		return world instanceof Level level && Bilge.holds(level, pos) ? Bilge.scoop(level, pos) : original.call(block, user, world, pos, state);
	}
}
