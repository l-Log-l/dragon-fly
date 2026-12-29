package dev.dragonfly.create.mixin.world;

import com.zurrtum.create.content.logistics.depot.EjectorItemEntity;
import dev.dragonfly.api.Relocated;
import dev.dragonfly.create.Launched;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Rotation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Вещь летит с катапульты корабля. */
@Mixin(value = EjectorItemEntity.class, remap = false)
abstract class EjectorItemEntityMixin implements Relocated {
	@Override
	public void relocated(UnaryOperator<BlockPos> moved, Rotation turn) {
		Launched.relocated((EjectorItemEntity) (Object) this, moved);
	}

	@Inject(method = "placeItemAtTarget", at = @At("TAIL"))
	private void dragonfly$free(boolean client, float time, CallbackInfo info) {
		Launched.free((EjectorItemEntity) (Object) this);
	}
}
