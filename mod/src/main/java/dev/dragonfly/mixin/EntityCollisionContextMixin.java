package dev.dragonfly.mixin;

import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.entity.Figure;
import dev.dragonfly.yard.Yard;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityCollisionContext.class)
abstract class EntityCollisionContextMixin {
	@Shadow
	@Final
	private @Nullable Entity entity;

	/** Выше ли блока существо: от этого зависит форма лесов и рыхлого снега. Блок во дворе, существо в мире — меряем во дворе. */
	@Inject(method = "isAbove", at = @At("HEAD"), cancellable = true)
	private void dragonfly$aboveInYard(VoxelShape shape, BlockPos pos, boolean otherwise, CallbackInfoReturnable<Boolean> result) {
		if (entity != null && Yard.contains(pos) && !Yard.contains(entity.getX())) {
			Construct construct = Constructs.at(entity.level(), pos);
			if (construct != null) {
				result.setReturnValue(Figure.of(construct, entity).minY > pos.getY() + shape.max(Direction.Axis.Y) - 1e-5);
			}
		}
	}
}
