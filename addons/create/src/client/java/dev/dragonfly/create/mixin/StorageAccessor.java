package dev.dragonfly.create.mixin;

import com.zurrtum.create.client.flywheel.api.visual.Visual;
import com.zurrtum.create.client.flywheel.impl.visualization.storage.Storage;
import java.util.Map;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = Storage.class, remap = false)
public interface StorageAccessor<T> {
	@Accessor("visuals")
	Map<T, Visual> dragonfly$visuals();
}
