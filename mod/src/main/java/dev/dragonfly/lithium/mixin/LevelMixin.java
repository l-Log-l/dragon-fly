package dev.dragonfly.lithium.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.entity.Walking;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Level.class)
abstract class LevelMixin {
	/** Свободно ли место, Lithium отвечает сам, мимо {@code noBlockCollision}. У метода два имени: при разработке и в готовой игре. */
	@ModifyReturnValue(
		method = {"noCollision(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Z", "method_8587"},
		at = @At("RETURN"), remap = false, require = 0
	)
	private boolean dragonfly$constructs(boolean free, @Nullable Entity entity, AABB box) {
		return free && Walking.free((Level) (Object) this, entity, box);
	}
}
