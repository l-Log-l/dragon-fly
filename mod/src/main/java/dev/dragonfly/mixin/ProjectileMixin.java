package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Sight;
import dev.dragonfly.entity.Visit;
import java.util.function.Consumer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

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

	/** Снаряд вылетает от глаз, а игра ставит его отвесно над ногами: у нависшей стены это внутри неё. */
	@Inject(method = "spawnProjectile(Lnet/minecraft/world/entity/projectile/Projectile;Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/item/ItemStack;Ljava/util/function/Consumer;)Lnet/minecraft/world/entity/projectile/Projectile;",
			at = @At("HEAD"))
	private static void dragonfly$fromEyes(Projectile shot, ServerLevel level, ItemStack stack, Consumer<?> aim, CallbackInfoReturnable<Projectile> info) {
		if (shot.getOwner() instanceof LivingEntity owner && !Constructs.of(level).isEmpty()) {
			Vec3 plumb = new Vec3(owner.getX(), owner.getEyeY(), owner.getZ()), aside = owner.getEyePosition().subtract(plumb);
			if (aside.lengthSqr() > 0 && shot.position().distanceToSqr(plumb) < 0.25) {
				shot.setPos(shot.position().add(aside));
			}
		}
	}
}
