package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.entity.Course;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.util.DefaultRandomPos;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(DefaultRandomPos.class)
abstract class DefaultRandomPosMixin {
	@WrapMethod(method = "getPos")
	private static @Nullable Vec3 dragonfly$around(PathfinderMob mob, int side, int height, Operation<Vec3> original) {
		return Course.among(mob, () -> original.call(mob, side, height));
	}

	@WrapMethod(method = "getPosTowards")
	private static @Nullable Vec3 dragonfly$towards(PathfinderMob mob, int side, int height, Vec3 to, double spread, Operation<Vec3> original) {
		return Course.among(mob, to, at -> original.call(mob, side, height, at, spread));
	}

	@WrapMethod(method = "getPosAway")
	private static @Nullable Vec3 dragonfly$away(PathfinderMob mob, int side, int height, Vec3 from, Operation<Vec3> original) {
		return Course.among(mob, from, at -> original.call(mob, side, height, at));
	}
}
