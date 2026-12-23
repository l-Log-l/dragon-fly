package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.entity.Crew;
import net.minecraft.world.TickRateManager;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(TickRateManager.class)
abstract class TickRateManagerMixin {
	/** Пока корабль не здесь, его команда замерла: не падает, не старится и не исчезает. */
	@ModifyReturnValue(method = "isEntityFrozen", at = @At("RETURN"))
	private boolean dragonfly$waits(boolean frozen, Entity entity) {
		return frozen || Crew.waits(entity);
	}
}
