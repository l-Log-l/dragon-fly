package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.entity.Visit;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FallingBlockEntity.class)
abstract class FallingBlockEntityMixin extends Entity {
	@Unique
	private @Nullable Visit dragonfly$landing;

	private FallingBlockEntityMixin(EntityType<?> type, Level level) {
		super(type, level);
	}

	/** Песок, упавший на палубу, становится блоком конструкции, а не мира: остаток тика он проводит во дворе. */
	@Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/item/FallingBlockEntity;handlePortal()V", shift = At.Shift.AFTER))
	private void dragonfly$land(CallbackInfo info) {
		Ride ride = Ride.of(this);
		Construct construct = ride != null && onGround() && ride.onConstruct() ? Constructs.of(level()).get(ride.footing().body) : null;
		if (construct != null) {
			dragonfly$landing = Visit.stand(this, construct);
		}
	}

	@WrapMethod(method = "tick")
	private void dragonfly$back(Operation<Void> original) {
		try {
			original.call();
		} finally {
			if (dragonfly$landing != null) {
				dragonfly$landing.close();
				dragonfly$landing = null;
			}
		}
	}
}
