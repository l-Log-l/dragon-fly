package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.entity.Course;
import java.util.function.ToDoubleFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.util.LandRandomPos;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;

/** Гуляющий по палубе выбирает место на ней же. */
@Mixin(LandRandomPos.class)
abstract class LandRandomPosMixin {
	@WrapMethod(method = "getPos(Lnet/minecraft/world/entity/PathfinderMob;IILjava/util/function/ToDoubleFunction;)Lnet/minecraft/world/phys/Vec3;")
	private static @Nullable Vec3 dragonfly$around(PathfinderMob mob, int side, int height, ToDoubleFunction<BlockPos> weight, Operation<Vec3> original) {
		return Course.among(mob, () -> original.call(mob, side, height, weight));
	}

	@WrapMethod(method = "getPosTowards")
	private static @Nullable Vec3 dragonfly$towards(PathfinderMob mob, int side, int height, Vec3 to, Operation<Vec3> original) {
		return Course.among(mob, to, at -> original.call(mob, side, height, at));
	}

	@WrapMethod(method = "getPosAway(Lnet/minecraft/world/entity/PathfinderMob;DDILnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;")
	private static @Nullable Vec3 dragonfly$away(PathfinderMob mob, double near, double far, int height, Vec3 from, Operation<Vec3> original) {
		return Course.among(mob, from, at -> original.call(mob, near, far, height, at));
	}
}
