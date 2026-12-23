package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Depths;
import dev.dragonfly.entity.Support;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Лодка в затопленном трюме, в бассейне на палубе и на самой палубе. */
@Mixin(AbstractBoat.class)
abstract class AbstractBoatMixin extends Entity {
	private AbstractBoatMixin(EntityType<?> type, Level level) {
		super(type, level);
	}

	/** Лодка ложится на поверхность, где бы та ни была. */
	@ModifyExpressionValue(method = "checkInWater", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
	private FluidState dragonfly$under(FluidState world, @Local BlockPos.MutableBlockPos pos) {
		return Depths.deep(level(), pos, getBoundingBox(), world);
	}

	@ModifyExpressionValue(method = {"getWaterLevelAbove", "isUnderwater"}, at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
	private FluidState dragonfly$above(FluidState world, @Local BlockPos.MutableBlockPos pos) {
		return Depths.around(level(), pos, getBoundingBox(), world);
	}

	@ModifyExpressionValue(method = "checkFallDamage", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
	private FluidState dragonfly$below(FluidState world) {
		return Depths.at(level(), blockPosition().below(), getX(), getY() - 1, getZ(), world);
	}

	/** На палубе лодка скользит так же, как по земле: чем, решает блок под ней. */
	@ModifyReturnValue(method = "getGroundFriction", at = @At("RETURN"))
	private float dragonfly$onDeck(float ground) {
		BlockState deck = Support.under(this);
		return deck == null ? ground : deck.getBlock().getFriction();
	}
}
