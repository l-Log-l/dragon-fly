package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.entity.Course;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.util.AirAndWaterRandomPos;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(AirAndWaterRandomPos.class)
abstract class AirAndWaterRandomPosMixin {
	@WrapMethod(method = "getPos")
	private static @Nullable Vec3 dragonfly$along(PathfinderMob mob, int side, int height, int fly, double x, double z, double spread, Operation<Vec3> original) {
		return Course.along(mob, x, z, way -> original.call(mob, side, height, fly, way.x, way.z, spread));
	}
}
