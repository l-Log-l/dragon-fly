package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.construct.Depths;
import dev.dragonfly.entity.Ride;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(FishingHook.class)
abstract class FishingHookMixin extends Projectile {
	/** Поверхность воды в игре на столько ниже верха клетки, а поплавок лежит на воде, пока он в одной клетке с ней. */
	@Unique
	private static final double dragonfly$ABOVE = 1 / 9.0;

	private FishingHookMixin(EntityType<? extends Projectile> type, Level level) {
		super(type, level);
	}

	@ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
	private FluidState dragonfly$floats(FluidState world) {
		FluidState here = Depths.at(level(), blockPosition(), getX(), getY() - dragonfly$ABOVE, getZ(), world);
		if (here != world) {
			Ride.bathe(this, here);
		}
		return here;
	}

	/** Сокровища ловятся в открытой воде, а не в трюме, даже если вокруг корабля море. */
	@ModifyReturnValue(method = "calculateOpenWater", at = @At("RETURN"))
	private boolean dragonfly$open(boolean open) {
		return open && Depths.hull(level(), getX(), getY() - dragonfly$ABOVE, getZ()) == null;
	}
}
