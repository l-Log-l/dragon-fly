package dev.dragonfly.mixin;

import dev.dragonfly.construct.Constructs;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.behavior.LongJumpUtil;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(LongJumpUtil.class)
abstract class LongJumpUtilMixin {
	/** Коза и лягушка прыгают на палубу: туда, где она сейчас в мире. */
	@ModifyVariable(method = "calculateJumpVectorForAngle", at = @At("HEAD"), argsOnly = true)
	private static Vec3 dragonfly$jumpTo(Vec3 to, Mob body) {
		return Constructs.toWorld(body.level(), to);
	}
}
