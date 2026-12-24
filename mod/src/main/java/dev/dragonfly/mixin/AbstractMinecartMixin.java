package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.entity.Rails;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.MinecartBehavior;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(AbstractMinecart.class)
abstract class AbstractMinecartMixin {
	/** Рельсы корабля стоят во дворе, и свой ход вагонетка делает там. */
	@WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/vehicle/minecart/MinecartBehavior;tick()V"))
	private void dragonfly$onRails(MinecartBehavior behavior, Operation<Void> original) {
		Rails.tick((AbstractMinecart) (Object) this, () -> original.call(behavior));
	}
}
