package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.entity.Visit;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(ShulkerBoxBlockEntity.class)
abstract class ShulkerBoxBlockEntityMixin {
	/** Крышка ящика поднимает стоящих на ней. */
	@WrapMethod(method = "moveCollidedEntities")
	private void dragonfly$lift(Level level, BlockPos pos, BlockState state, Operation<Void> original) {
		Visit.all(level, new AABB(pos).inflate(1), () -> original.call(level, pos, state));
	}
}
