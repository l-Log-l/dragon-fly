package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.yard.Yard;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** То же, что для клеток: одна точка во дворе, другая в мире. */
@Mixin(Vec3.class)
abstract class Vec3Mixin {
	@Shadow
	@Final
	public double x;
	@Shadow
	@Final
	public double y;
	@Shadow
	@Final
	public double z;

	@ModifyReturnValue(method = "distanceTo", at = @At("RETURN"))
	private double dragonfly$far(double far, Vec3 to) {
		return Yard.apart(x, z, to.x, to.z) ? Math.sqrt(Constructs.apart(far * far, x, y, z, to.x, to.y, to.z)) : far;
	}

	@ModifyReturnValue(method = "distanceToSqr(Lnet/minecraft/world/phys/Vec3;)D", at = @At("RETURN"))
	private double dragonfly$farPoint(double far, Vec3 to) {
		return Yard.apart(x, z, to.x, to.z) ? Constructs.apart(far, x, y, z, to.x, to.y, to.z) : far;
	}

	@ModifyReturnValue(method = "distanceToSqr(DDD)D", at = @At("RETURN"))
	private double dragonfly$farPlace(double far, double toX, double toY, double toZ) {
		return Yard.apart(x, z, toX, toZ) ? Constructs.apart(far, x, y, z, toX, toY, toZ) : far;
	}

	@ModifyReturnValue(method = "closerThan(Lnet/minecraft/world/phys/Vec3;DD)Z", at = @At("RETURN"))
	private boolean dragonfly$near(boolean near, Vec3 to, double aside, double above) {
		if (!Yard.apart(x, z, to.x, to.z)) {
			return near;
		}
		Vec3 here = Constructs.anywhere(x, y, z), there = Constructs.anywhere(to.x, to.y, to.z);
		return here != null && there != null && here.closerThan(there, aside, above);
	}
}
