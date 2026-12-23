package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.entity.Course;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.behavior.InteractWithDoor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Житель открывает двери на своём пути и закрывает за собой. */
@Mixin(InteractWithDoor.class)
abstract class InteractWithDoorMixin {
	@ModifyExpressionValue(
		method = {"method_46966", "closeDoorsThatIHaveOpenedOrPassedThrough"},
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/pathfinder/Node;asBlockPos()Lnet/minecraft/core/BlockPos;")
	)
	private static BlockPos dragonfly$door(BlockPos pos, @Local(argsOnly = true) ServerLevel level) {
		BlockPos door = Course.door(level, pos);
		return door == null ? pos : door;
	}
}
