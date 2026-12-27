package dev.dragonfly.lithium.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.construct.Sight;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerExplosion.class)
abstract class ServerExplosionMixin {
	/** Заслонён ли кто-то от взрыва, Lithium смотрит своим лучом, мимо {@code Level.clip}, а борт корабля заслоняет не хуже стены. */
	@WrapOperation(method = "getSeenPercent", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;clip(Lnet/minecraft/world/level/ClipContext;)Lnet/minecraft/world/phys/BlockHitResult;"))
	private static BlockHitResult dragonfly$shield(Level level, ClipContext ray, Operation<BlockHitResult> original) {
		BlockHitResult hit = Sight.clip(level, ray);
		return hit == null ? original.call(level, ray) : hit;
	}
}
