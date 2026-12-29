package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.zurrtum.create.client.content.contraptions.elevator.ElevatorControlsHandler;
import dev.dragonfly.create.Reach;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Этаж выбирают колёсиком, глядя на пульт в кабине. */
@Mixin(value = ElevatorControlsHandler.class, remap = false)
abstract class ElevatorControlsHandlerMixin {
	@WrapOperation(method = "onScroll", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/AABB;intersects(Lnet/minecraft/world/phys/AABB;)Z", remap = true))
	private static boolean dragonfly$near(AABB contraption, AABB around, Operation<Boolean> original) {
		return original.call(contraption, Reach.beside(contraption, around));
	}
}
