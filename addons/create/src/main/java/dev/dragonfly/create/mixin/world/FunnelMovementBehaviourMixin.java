package dev.dragonfly.create.mixin.world;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.content.contraptions.behaviour.MovementContext;
import com.zurrtum.create.content.logistics.funnel.FunnelMovementBehaviour;
import dev.dragonfly.api.Construct;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;

/** Воронка на постройке подбирает вещи с палубы и кладёт их туда. */
@Mixin(value = FunnelMovementBehaviour.class, remap = false)
abstract class FunnelMovementBehaviourMixin {
	@WrapMethod(method = {"extract", "succ"})
	private void dragonfly$among(MovementContext context, BlockPos pos, Operation<Void> original) {
		Construct.among(context.world, new AABB(pos).inflate(1), () -> original.call(context, pos));
	}
}
