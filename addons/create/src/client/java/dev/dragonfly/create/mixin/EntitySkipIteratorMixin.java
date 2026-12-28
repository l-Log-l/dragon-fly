package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.zurrtum.create.client.flywheel.lib.visualization.VisualizationHelper;
import dev.dragonfly.create.Riders;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Кто на корабле, того Flywheel отдаёт игре. */
@Mixin(value = VisualizationHelper.EntitySkipIterator.class, remap = false)
abstract class EntitySkipIteratorMixin {
	@WrapOperation(method = "hasNext", at = @At(value = "INVOKE", target = "Lcom/zurrtum/create/client/flywheel/lib/visualization/VisualizationHelper;skipVanillaRender"))
	private boolean dragonfly$aboard(Entity entity, Operation<Boolean> original) {
		return original.call(entity) && !Riders.has(entity);
	}
}
