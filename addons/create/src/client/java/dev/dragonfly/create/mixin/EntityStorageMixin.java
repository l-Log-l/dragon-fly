package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.zurrtum.create.client.flywheel.api.visual.EntityVisual;
import com.zurrtum.create.client.flywheel.api.visualization.EntityVisualizer;
import com.zurrtum.create.client.flywheel.api.visualization.VisualizationContext;
import com.zurrtum.create.client.flywheel.impl.visualization.storage.EntityStorage;
import dev.dragonfly.create.Decks;
import dev.dragonfly.create.Riders;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Помнит, кто из существ сейчас на корабле, а тому, что живёт в его дворе, — лопастям, поршням — даёт его начало отсчёта. */
@Mixin(value = EntityStorage.class, remap = false)
abstract class EntityStorageMixin implements Riders.Holder {
	@Unique
	private final Riders dragonfly$riders = new Riders();

	@Override
	public Riders dragonfly$riders() {
		return dragonfly$riders;
	}

	@WrapOperation(method = "createRaw", at = @At(value = "INVOKE", target = "Lcom/zurrtum/create/client/flywheel/api/visualization/EntityVisualizer;createVisual"))
	private EntityVisual<?> dragonfly$aboard(EntityVisualizer<?> visualizer, VisualizationContext world, Entity entity, float part, Operation<EntityVisual<?>> original) {
		VisualizationContext place = ((Decks.Holder) this).dragonfly$decks().context(world, entity, entity.level(), entity.blockPosition());
		return original.call(visualizer, place, entity, part);
	}
}
