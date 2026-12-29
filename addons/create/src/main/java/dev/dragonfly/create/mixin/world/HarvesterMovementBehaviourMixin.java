package dev.dragonfly.create.mixin.world;

import com.zurrtum.create.content.contraptions.actors.harvester.HarvesterMovementBehaviour;
import com.zurrtum.create.content.contraptions.behaviour.MovementContext;
import dev.dragonfly.create.Overboard;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Комбайн на корабле жнёт и то поле, над которым он висит. */
@Mixin(value = HarvesterMovementBehaviour.class, remap = false)
abstract class HarvesterMovementBehaviourMixin {
	@ModifyVariable(method = "visitNewPosition", at = @At("HEAD"), argsOnly = true)
	private BlockPos dragonfly$overboard(BlockPos pos, MovementContext context) {
		return Overboard.at(context.world, pos);
	}
}
