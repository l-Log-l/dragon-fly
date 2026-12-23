package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.entity.Visit;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(PistonMovingBlockEntity.class)
abstract class PistonMovingBlockEntityMixin {
	/** Поршень конструкции толкает тех, кто у него на пути: на это время они рядом с ним, во дворе. */
	@WrapMethod(method = {"moveCollidedEntities", "moveStuckEntities"})
	private static void dragonfly$push(Level level, BlockPos pos, float progress, PistonMovingBlockEntity piston, Operation<Void> original) {
		Visit.all(level, new AABB(pos).inflate(1.5), () -> original.call(level, pos, progress, piston));
	}
}
