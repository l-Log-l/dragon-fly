package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Sight;
import dev.dragonfly.entity.Visit;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Projectile.class)
abstract class ProjectileMixin {
	/** Мишень и колокол смотрят, куда именно в них попали. */
	@WrapOperation(method = "onHitBlock", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/block/state/BlockState;onProjectileHit(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/phys/BlockHitResult;Lnet/minecraft/world/entity/projectile/Projectile;)V"))
	private void dragonfly$hitInYard(BlockState block, Level level, BlockState state, BlockHitResult hit, Projectile self, Operation<Void> original) {
		Construct construct = Constructs.at(level, hit.getBlockPos());
		if (construct == null) {
			original.call(block, level, state, hit, self);
			return;
		}
		try (Visit visit = Visit.stand(self, construct)) {
			original.call(block, level, state, Sight.inYard(level, hit), self);
		}
	}
}
