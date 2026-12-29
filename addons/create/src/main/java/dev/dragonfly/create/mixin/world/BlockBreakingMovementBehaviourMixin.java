package dev.dragonfly.create.mixin.world;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.content.contraptions.behaviour.MovementContext;
import com.zurrtum.create.content.kinetics.base.BlockBreakingMovementBehaviour;
import dev.dragonfly.api.Construct;
import dev.dragonfly.create.Overboard;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Бур на поршне корабля достаёт и до земли под ним. */
@Mixin(value = BlockBreakingMovementBehaviour.class, remap = false)
abstract class BlockBreakingMovementBehaviourMixin {
	/** Дальше этого от середины бура начатый блок уже не достать. */
	private static final double REACH = 1.75;

	@ModifyVariable(method = "visitNewPosition", at = @At("HEAD"), argsOnly = true)
	private BlockPos dragonfly$overboard(BlockPos pos, MovementContext context) {
		return Overboard.at(context.world, pos);
	}

	/** Корабль унесло от блока, который он не догрыз. */
	@Inject(method = "tickBreaker", at = @At("HEAD"))
	private void dragonfly$carriedAway(MovementContext context, CallbackInfo info) {
		if (!context.world.isClientSide() && context.position != null) {
			BlockPos pos = context.data.read("BreakingPos", BlockPos.CODEC).orElse(null);
			if (pos != null && Construct.at(context.world, pos) != Construct.at(context.world, BlockPos.containing(context.position))
					&& Vec3.atCenterOf(pos).distanceTo(context.position) > REACH) {
				((BlockBreakingMovementBehaviour) (Object) this).cancelStall(context);
			}
		}
	}

	@WrapMethod(method = "damageEntities")
	private void dragonfly$among(MovementContext context, BlockPos pos, Level level, Operation<Void> original) {
		Construct.among(level, new AABB(pos), () -> original.call(context, pos, level));
	}
}
