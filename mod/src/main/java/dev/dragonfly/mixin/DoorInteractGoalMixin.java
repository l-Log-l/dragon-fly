package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.entity.Course;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.DoorInteractGoal;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Зомби ломает дверь каюты, а разбойник её открывает. */
@Mixin(DoorInteractGoal.class)
abstract class DoorInteractGoalMixin {
	@Shadow
	protected Mob mob;
	@Shadow
	protected BlockPos doorPos;

	@WrapMethod(method = "canUse")
	private boolean dragonfly$onDeck(Operation<Boolean> original) {
		return Course.among(mob, () -> original.call());
	}

	@WrapMethod(method = {"start", "tick"})
	private void dragonfly$atDoor(Operation<Void> original) {
		Course.among(mob, doorPos, () -> original.call());
	}

	/** Дверь может стоять и на другом корабле, и на причале: по пути она в этой клетке, а на деле — в своей. */
	@WrapOperation(method = "canUse", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/DoorBlock;isWoodenDoor(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;)Z"))
	private boolean dragonfly$door(Level level, BlockPos pos, Operation<Boolean> original) {
		if (original.call(level, pos)) {
			return true;
		}
		BlockPos door = Course.door(level, pos);
		if (door == null || !original.call(level, door)) {
			return false;
		}
		doorPos = door;
		return true;
	}
}
