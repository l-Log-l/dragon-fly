package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.dragonfly.construct.Depths;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Player.class)
abstract class PlayerWaterMixin extends LivingEntity {
	private PlayerWaterMixin(EntityType<? extends LivingEntity> type, Level level) {
		super(type, level);
	}

	/** Пловец не всплывает выше поверхности, а она у отсека своя. */
	@ModifyExpressionValue(method = "travel", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
	private FluidState dragonfly$overhead(FluidState world) {
		double y = getY() + 0.9;
		return Depths.at(level(), BlockPos.containing(getX(), y, getZ()), getX(), y, getZ(), world);
	}
}
