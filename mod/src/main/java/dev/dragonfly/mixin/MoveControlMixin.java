package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.entity.Course;
import dev.dragonfly.entity.Visit;
import dev.dragonfly.yard.Yard;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.control.MoveControl;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Куда моб шагает. Само место всегда в мире: летающие и плавающие идут к нему по-своему, и блоки им не нужны. */
@Mixin(MoveControl.class)
abstract class MoveControlMixin {
	@Shadow
	@Final
	protected Mob mob;
	@Shadow
	protected double wantedX;
	@Shadow
	protected double wantedY;
	@Shadow
	protected double wantedZ;
	@Shadow
	protected MoveControl.Operation operation;

	@WrapMethod(method = "setWantedPosition")
	private void dragonfly$inWorld(double x, double y, double z, double speed, Operation<Void> original) {
		if (!Yard.contains(x)) {
			original.call(x, y, z, speed);
			return;
		}
		Construct ship = Constructs.at(mob.level(), x, z);
		if (ship != null) {
			Vec3 at = ship.toWorld(x, y, z);
			original.call(at.x, at.y, at.z, speed);
		}
	}

	/** А ходящий смотрит, не пора ли прыгнуть и есть ли куда ступить вбок, — по блокам палубы. */
	@WrapMethod(method = "tick")
	private void dragonfly$onDeck(Operation<Void> original) {
		Construct deck = operation == MoveControl.Operation.MOVE_TO || operation == MoveControl.Operation.STRAFE ? Course.deck(mob) : null;
		try (Visit visit = Visit.stand(mob, deck)) {
			if (visit == null) {
				original.call();
				return;
			}
			Vec3 wanted = new Vec3(wantedX, wantedY, wantedZ), there = deck.toYard(wanted);
			wantedX = there.x;
			wantedY = there.y;
			wantedZ = there.z;
			original.call();
			wantedX = wanted.x;
			wantedY = wanted.y;
			wantedZ = wanted.z;
		}
	}
}
