package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.construct.Depths;
import dev.dragonfly.entity.Walking;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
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

	/** Свободно ли вокруг, сфера спрашивает безымянно, а среди блоков корабля важно, чья это коробка. */
	@WrapOperation(method = {"<init>(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;I)V", "tick"}, at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/Level;noCollision(Lnet/minecraft/world/phys/AABB;)Z"))
	private boolean dragonfly$ownBox(Level level, AABB box, Operation<Boolean> original) {
		return level.noCollision(this, box);
	}

	@WrapMethod(method = "unstuckIfPossible")
	private void dragonfly$outOfHull(double far, Operation<Void> original) {
		Walking.unstick(this, () -> original.call(far));
	}
}
