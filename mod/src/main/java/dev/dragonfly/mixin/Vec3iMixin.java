package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.yard.Yard;
import net.minecraft.core.Vec3i;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Далеко ли блок двора от места в мире. Так игра и моды решают, дошёл ли моб до сундука и его ли это кровать. */
@Mixin(Vec3i.class)
abstract class Vec3iMixin {
	@Shadow
	public abstract int getX();

	@Shadow
	public abstract int getY();

	@Shadow
	public abstract int getZ();

	@ModifyReturnValue(method = "distToCenterSqr(DDD)D", at = @At("RETURN"))
	private double dragonfly$toPoint(double far, double x, double y, double z) {
		return Yard.apart(getX(), getZ(), x, z) ? Constructs.apart(far, getX() + 0.5, getY() + 0.5, getZ() + 0.5, x, y, z) : far;
	}

	/** Между углами клеток столько же, сколько между их серединами, но углы у повёрнутых не совпадают. */
	@ModifyReturnValue(method = "distToLowCornerSqr", at = @At("RETURN"))
	private double dragonfly$toCell(double far, double x, double y, double z) {
		return Yard.apart(getX(), getZ(), x, z) ? Constructs.apart(far, getX() + 0.5, getY() + 0.5, getZ() + 0.5, x + 0.5, y + 0.5, z + 0.5) : far;
	}

	@ModifyReturnValue(method = "distManhattan", at = @At("RETURN"))
	private int dragonfly$steps(int far, Vec3i to) {
		return Yard.apart(getX(), getZ(), to.getX(), to.getZ()) ? Constructs.steps(far, (Vec3i) (Object) this, to, Vec3i::distManhattan) : far;
	}

	@ModifyReturnValue(method = "distChessboard", at = @At("RETURN"))
	private int dragonfly$moves(int far, Vec3i to) {
		return Yard.apart(getX(), getZ(), to.getX(), to.getZ()) ? Constructs.steps(far, (Vec3i) (Object) this, to, Vec3i::distChessboard) : far;
	}
}
