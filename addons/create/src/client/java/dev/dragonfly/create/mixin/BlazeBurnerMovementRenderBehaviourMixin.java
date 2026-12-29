package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.zurrtum.create.client.content.processing.burner.BlazeBurnerMovementRenderBehaviour;
import com.zurrtum.create.content.contraptions.behaviour.MovementContext;
import dev.dragonfly.create.Overboard;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** И тот, что едет на постройке. */
@Mixin(value = BlazeBurnerMovementRenderBehaviour.class, remap = false)
abstract class BlazeBurnerMovementRenderBehaviourMixin {
	@ModifyExpressionValue(method = "getTargetAngle", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;position()Lnet/minecraft/world/phys/Vec3;", remap = true))
	private Vec3 dragonfly$look(Vec3 player, @Local(argsOnly = true) MovementContext context) {
		return Overboard.place(context.world, player, BlockPos.containing(context.position));
	}
}
