package dev.dragonfly.create.mixin;

import com.zurrtum.create.client.flywheel.impl.visualization.storage.EntityStorage;
import dev.dragonfly.create.Riders;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Помнит, кто из существ сейчас на корабле. */
@Mixin(value = EntityStorage.class, remap = false)
abstract class EntityStorageMixin implements Riders.Holder {
	@Unique
	private final Riders dragonfly$riders = new Riders();

	@Override
	public Riders dragonfly$riders() {
		return dragonfly$riders;
	}
}
