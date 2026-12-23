package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.dragonfly.construct.Depths;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ExperienceOrb.class)
abstract class ExperienceOrbMixin extends Entity {
	private ExperienceOrbMixin(EntityType<?> type, Level level) {
		super(type, level);
	}

	/** Лава подбрасывает сферы опыта — и та, что залита в трюм. */
	@ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
	private FluidState dragonfly$inHold(FluidState world) {
		return Depths.at(level(), blockPosition(), getX(), getY(), getZ(), world);
	}
}
