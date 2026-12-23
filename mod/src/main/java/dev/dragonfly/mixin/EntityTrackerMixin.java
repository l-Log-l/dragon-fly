package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.entity.Course;
import dev.dragonfly.entity.Figure;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.behavior.EntityTracker;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(EntityTracker.class)
abstract class EntityTrackerMixin {
	@Shadow
	@Final
	private Entity entity;
	@Shadow
	@Final
	private boolean targetEyeHeight;

	/** Идут к нему — в клетку палубы, на которой он стоит. */
	@ModifyReturnValue(method = "currentBlockPosition", at = @At("RETURN"))
	private BlockPos dragonfly$onDeck(BlockPos cell) {
		Construct deck = Course.deck(entity);
		return deck == null ? cell : Figure.cell(deck, entity, targetEyeHeight ? entity.getEyeHeight() : 0);
	}
}
