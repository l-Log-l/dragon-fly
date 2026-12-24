package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.entity.Visit;
import net.minecraft.world.entity.vehicle.minecart.MinecartHopper;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(MinecartHopper.class)
abstract class MinecartHopperMixin {
	/** На корабле над воронкой его сундук, а у причала бывает и чужой. Сначала — свой. */
	@WrapMethod(method = "suckInItems")
	private boolean dragonfly$fromShip(Operation<Boolean> original) {
		MinecartHopper self = (MinecartHopper) (Object) this;
		Construct ship = Ride.host(self);
		if (ship != null) {
			try (Visit visit = Visit.stand(self, ship)) {
				if (original.call()) {
					return true;
				}
			}
		}
		return original.call();
	}
}
