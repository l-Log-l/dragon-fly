package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.entity.Course;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.util.RandomPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(RandomPos.class)
abstract class RandomPosMixin {
	/** Привязанный гуляет вокруг своего узла, где бы тот ни был. */
	@ModifyExpressionValue(method = "generateRandomPosTowardDirection", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/PathfinderMob;getHomePosition()Lnet/minecraft/core/BlockPos;"))
	private static BlockPos dragonfly$home(BlockPos home, @Local(argsOnly = true) PathfinderMob mob) {
		return Course.local(mob, home);
	}
}
