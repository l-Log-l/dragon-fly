package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.entity.Visit;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BellBlockEntity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(BellBlockEntity.class)
abstract class BellBlockEntityMixin {
	/** Искры колокола показывают, в какой стороне налётчики, — и на развёрнутом корабле тоже. */
	@WrapMethod(method = "showBellParticles")
	private static void dragonfly$beside(Level level, BlockPos pos, List<LivingEntity> near, Operation<Void> original) {
		Visit.all(level, new AABB(pos).inflate(48), () -> original.call(level, pos, near));
	}
}
