package dev.dragonfly.mixin;

import dev.dragonfly.construct.Constructs;
import dev.dragonfly.entity.Walking;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractArrow.class)
abstract class AbstractArrowMixin extends Entity {
	private AbstractArrowMixin(EntityType<?> type, Level level) {
		super(type, level);
	}

	/** Застряла в корабле — плывёт с ним. */
	@Inject(method = "onHitBlock", at = @At("RETURN"))
	private void dragonfly$stick(BlockHitResult hit, CallbackInfo info) {
		Walking walking = Constructs.of(level()).walking();
		if (walking != null) {
			walking.stick(this, Constructs.at(level(), hit.getBlockPos()));
		}
	}

	@Inject(method = "startFalling", at = @At("RETURN"))
	private void dragonfly$fall(CallbackInfo info) {
		Walking walking = Constructs.of(level()).walking();
		if (walking != null) {
			walking.slip(this);
		}
	}
}
