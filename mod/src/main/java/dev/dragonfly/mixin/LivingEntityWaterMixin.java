package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.dragonfly.construct.Depths;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** По какой жидкости существо ходит и чем дышит. */
@Mixin(LivingEntity.class)
abstract class LivingEntityWaterMixin extends Entity {
	private LivingEntityWaterMixin(EntityType<?> type, Level level) {
		super(type, level);
	}

	@ModifyExpressionValue(method = "travel", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
	private FluidState dragonfly$atFeet(FluidState world) {
		return Depths.at(level(), blockPosition(), getX(), getY(), getZ(), world);
	}

	/** В столбе пузырей не задыхаются: ни в море, ни в бассейне на палубе. */
	@ModifyExpressionValue(method = "baseTick", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/server/level/ServerLevel;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
	private BlockState dragonfly$atEyes(BlockState world) {
		return Depths.block(level(), getX(), getEyeY(), getZ(), world);
	}
}
