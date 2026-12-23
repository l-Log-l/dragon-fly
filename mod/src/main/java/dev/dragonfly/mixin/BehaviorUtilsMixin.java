package dev.dragonfly.mixin;

import dev.dragonfly.construct.Constructs;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(BehaviorUtils.class)
abstract class BehaviorUtilsMixin {
	/** Тихоня бросает вещь к нотному блоку корабля. */
	@ModifyVariable(
		method = "throwItem(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;F)V",
		at = @At("HEAD"), argsOnly = true, ordinal = 0
	)
	private static Vec3 dragonfly$throwTo(Vec3 to, LivingEntity thrower) {
		return Constructs.toWorld(thrower.level(), to);
	}
}
