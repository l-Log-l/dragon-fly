package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.entity.Course;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Пчела кружит возле своего улья. */
@Mixin(targets = "net.minecraft.world.entity.animal.bee.Bee$BeeWanderGoal")
abstract class BeeWanderGoalMixin {
	@Shadow
	@Final
	Bee field_20380;

	@WrapMethod(method = "findPos")
	private @Nullable Vec3 dragonfly$onDeck(Operation<Vec3> original) {
		return Course.among(field_20380, () -> original.call());
	}

	@ModifyExpressionValue(method = "findPos", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;atCenterOf(Lnet/minecraft/core/Vec3i;)Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 dragonfly$hive(Vec3 hive) {
		Vec3 local = Course.local(field_20380, hive);
		return local == null ? field_20380.position() : local;
	}
}
