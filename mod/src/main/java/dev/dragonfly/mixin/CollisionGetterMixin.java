package dev.dragonfly.mixin;

import dev.dragonfly.construct.Constructs;
import dev.dragonfly.entity.Walking;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(CollisionGetter.class)
interface CollisionGetterMixin {
	/** Место занято и тогда, когда в нём блоки конструкции: по этому игра решает, выпрямиться ли, застрял ли предмет, поставить ли лодку. */
	@Inject(method = "noBlockCollision(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Z)Z", at = @At("RETURN"), cancellable = true)
	private void dragonfly$constructs(@Nullable Entity entity, AABB box, boolean liquids, CallbackInfoReturnable<Boolean> result) {
		if (result.getReturnValue() && this instanceof Level level) {
			Walking walking = Constructs.of(level).walking();
			if (walking != null && !(entity == null ? walking.fits(box) : walking.fits(entity, box))) {
				result.setReturnValue(false);
			}
		}
	}
}
