package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.zurrtum.create.client.flywheel.api.visual.BlockEntityVisual;
import com.zurrtum.create.client.flywheel.api.visualization.BlockEntityVisualizer;
import com.zurrtum.create.client.flywheel.api.visualization.VisualizationContext;
import com.zurrtum.create.client.flywheel.impl.visualization.storage.BlockEntityStorage;
import dev.dragonfly.create.Decks;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Механизму на корабле даёт начало отсчёта его корабля. */
@Mixin(value = BlockEntityStorage.class, remap = false)
abstract class BlockEntityStorageMixin {
	@WrapOperation(method = "createRaw", at = @At(value = "INVOKE", target = "Lcom/zurrtum/create/client/flywheel/api/visualization/BlockEntityVisualizer;createVisual"))
	private BlockEntityVisual<?> dragonfly$aboard(BlockEntityVisualizer<?> visualizer, VisualizationContext world, BlockEntity machine, float part, Operation<BlockEntityVisual<?>> original) {
		VisualizationContext place = ((Decks.Holder) this).dragonfly$decks().context(world, machine, machine.getLevel(), machine.getBlockPos());
		return original.call(visualizer, place, machine, part);
	}
}
