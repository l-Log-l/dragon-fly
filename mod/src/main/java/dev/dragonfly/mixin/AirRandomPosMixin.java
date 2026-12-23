package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.entity.Course;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.util.AirRandomPos;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(AirRandomPos.class)
abstract class AirRandomPosMixin {
	@WrapMethod(method = "getPosTowards")
	private static @Nullable Vec3 dragonfly$towards(PathfinderMob mob, int side, int height, int fly, Vec3 to, double spread, Operation<Vec3> original) {
		return Course.among(mob, to, at -> original.call(mob, side, height, fly, at, spread));
	}
}
