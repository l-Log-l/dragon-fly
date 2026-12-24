package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.entity.Visit;
import dev.dragonfly.yard.Yard;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.MinecartBehavior;
import net.minecraft.world.entity.vehicle.minecart.OldMinecartBehavior;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(OldMinecartBehavior.class)
abstract class OldMinecartBehaviorMixin extends MinecartBehavior {
	private OldMinecartBehaviorMixin(AbstractMinecart cart) {
		super(cart);
	}

	/** Седок смотрит и толкается в мире, а рельсы — во дворе. */
	@ModifyExpressionValue(method = "moveAlongTrack", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;getLastClientMoveIntent()Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 dragonfly$intent(Vec3 intent) {
		Visit visit = Visit.of(minecart);
		return visit == null ? intent : visit.construct().frame().turnIn(intent);
	}

	/** Кого вагонетка толкнёт или подберёт, те на это время стоят у тех же рельсов. */
	@WrapMethod(method = "pushAndPickupEntities")
	private boolean dragonfly$together(Operation<Boolean> original) {
		if (!Yard.contains(getX())) {
			return original.call();
		}
		boolean[] again = {false};
		Visit.all(level(), minecart.getBoundingBox().inflate(0.2, 0, 0.2), () -> again[0] = original.call());
		return again[0];
	}
}
