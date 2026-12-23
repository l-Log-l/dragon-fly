package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.yard.Yard;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.control.LookControl;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(LookControl.class)
abstract class LookControlMixin {
	@Shadow
	@Final
	protected Mob mob;

	/** Смотрит на блок палубы — туда, где он в мире. */
	@WrapMethod(method = "setLookAt(DDDFF)V")
	private void dragonfly$inWorld(double x, double y, double z, float turn, float tilt, Operation<Void> original) {
		if (!Yard.contains(x)) {
			original.call(x, y, z, turn, tilt);
			return;
		}
		Construct ship = Constructs.at(mob.level(), x, z);
		if (ship != null) {
			Vec3 at = ship.toWorld(x, y, z);
			original.call(at.x, at.y, at.z, turn, tilt);
		}
	}
}
