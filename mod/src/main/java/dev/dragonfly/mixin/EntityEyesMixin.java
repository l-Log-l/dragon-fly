package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.entity.Figure;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Глаза у стены, нависшей над накренённой палубой, — перед стеной, а не внутри неё: оттуда существо смотрит, тянется и стреляет. */
@Mixin(Entity.class)
abstract class EntityEyesMixin {
	@Shadow
	public abstract float getEyeHeight();

	@ModifyReturnValue(method = {"getEyePosition()Lnet/minecraft/world/phys/Vec3;", "getEyePosition(F)Lnet/minecraft/world/phys/Vec3;"}, at = @At("RETURN"))
	private Vec3 dragonfly$eyes(Vec3 eye) {
		return Figure.eyes((Entity) (Object) this, eye, getEyeHeight());
	}
}
