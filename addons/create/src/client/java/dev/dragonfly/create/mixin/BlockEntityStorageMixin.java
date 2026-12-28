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
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Механизму на корабле даёт начало отсчёта его корабля. */
@Mixin(value = BlockEntityStorage.class, remap = false)
abstract class BlockEntityStorageMixin implements Decks.Holder {
	@Unique
	private final Decks dragonfly$decks = new Decks();

	@Override
	public Decks dragonfly$decks() {
		return dragonfly$decks;
	}

	@WrapOperation(method = "createRaw", at = @At(value = "INVOKE", target = "Lcom/zurrtum/create/client/flywheel/api/visualization/BlockEntityVisualizer;createVisual"))
	private BlockEntityVisual<?> dragonfly$aboard(BlockEntityVisualizer<?> visualizer, VisualizationContext world, BlockEntity machine, float part, Operation<BlockEntityVisual<?>> original) {
		return original.call(visualizer, dragonfly$decks.context(world, machine), machine, part);
	}

	@Inject(method = "remove", at = @At("TAIL"))
	private void dragonfly$gone(BlockEntity machine, CallbackInfo call) {
		dragonfly$decks.remove(machine);
	}

	@Inject(method = "recreateAll", at = @At("HEAD"))
	private void dragonfly$anew(CallbackInfo call) {
		dragonfly$decks.clear();
	}

	@Inject(method = "invalidate", at = @At("TAIL"))
	private void dragonfly$over(CallbackInfo call) {
		dragonfly$decks.clear();
	}
}
