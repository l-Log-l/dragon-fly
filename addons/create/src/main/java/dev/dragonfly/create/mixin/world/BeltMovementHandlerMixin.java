package dev.dragonfly.create.mixin.world;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.content.kinetics.belt.BeltBlockEntity;
import com.zurrtum.create.content.kinetics.belt.transport.BeltMovementHandler;
import com.zurrtum.create.content.kinetics.belt.transport.BeltMovementHandler.TransportedEntityInfo;
import dev.dragonfly.api.Construct;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;

/** Лента корабля везёт того, кто на ней стоит. */
@Mixin(value = BeltMovementHandler.class, remap = false)
abstract class BeltMovementHandlerMixin {
	@WrapMethod(method = "transportEntity")
	private static void dragonfly$among(BeltBlockEntity belt, Entity entity, TransportedEntityInfo info, Operation<Void> original) {
		Construct ship = Construct.at(belt.getLevel(), belt.getBlockPos());
		if (ship == null) {
			original.call(belt, entity, info);
		} else {
			ship.among(entity, () -> original.call(belt, entity, info));
		}
	}
}
