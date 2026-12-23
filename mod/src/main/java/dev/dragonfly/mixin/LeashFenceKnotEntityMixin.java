package dev.dragonfly.mixin;

import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.yard.Yard;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Узел завязан на заборе двора, а сам стоит в мире, там, где этот забор видно. */
@Mixin(LeashFenceKnotEntity.class)
abstract class LeashFenceKnotEntityMixin extends BlockAttachedEntity {
	private LeashFenceKnotEntityMixin(EntityType<? extends BlockAttachedEntity> type, Level level) {
		super(type, level);
	}

	@Inject(method = "recalculateBoundingBox", at = @At("TAIL"))
	private void dragonfly$atTheFence(CallbackInfo info) {
		Construct construct = Constructs.at(level(), pos);
		if (construct != null) {
			dragonfly$place(construct.toWorld(position()));
		}
	}

	@Unique
	private void dragonfly$place(Vec3 at) {
		Vec3 by = at.subtract(position());
		setPosRaw(at.x, at.y, at.z);
		setBoundingBox(getBoundingBox().move(by));
	}

	/** Узел едет вместе с кораблём, а забор у него прежний. */
	@Override
	public void setPos(double x, double y, double z) {
		Ride ride = Ride.of(this);
		if (ride == null || ride.host() == 0 || Yard.contains(x)) {
			super.setPos(x, y, z);
		} else {
			dragonfly$place(new Vec3(x, y, z));
		}
	}

	@Override
	public void tick() {
		if (!level().isClientSide() && Yard.contains(pos) && Constructs.at(level(), pos) == null) {
			// корабля больше нет, а с ним и забора
			discard();
			return;
		}
		super.tick();
	}
}
