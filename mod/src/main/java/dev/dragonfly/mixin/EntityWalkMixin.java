package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.entity.Support;
import dev.dragonfly.entity.Walking;
import dev.dragonfly.yard.Yard;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Ход существа: рядом с конструкциями его считает движок, а игра получает итог в тех же словах, что и всегда. */
@Mixin(Entity.class)
abstract class EntityWalkMixin implements Ride.Holder {
	@Shadow
	private Level level;
	@Shadow
	public Optional<BlockPos> mainSupportingBlockPos;
	@Shadow
	private boolean onGroundNoBlocks;
	@Shadow
	public boolean verticalCollisionBelow;
	@Shadow
	public boolean noPhysics;
	@Unique
	private @Nullable Ride dragonfly$ride;

	@Shadow
	public abstract @Nullable Entity getVehicle();

	@Override
	public @Nullable Ride dragonfly$ride() {
		return dragonfly$ride;
	}

	@Override
	public void dragonfly$ride(Ride ride) {
		dragonfly$ride = ride;
	}

	@Unique
	private boolean dragonfly$walked() {
		return dragonfly$ride != null && dragonfly$ride.walked();
	}

	@Inject(method = "collide", at = @At("HEAD"), cancellable = true)
	private void dragonfly$walk(Vec3 motion, CallbackInfoReturnable<Vec3> result) {
		Walking walking = Constructs.of(level).walking();
		Vec3 way = walking == null ? null : walking.walk((Entity) (Object) this, motion);
		if (way != null) {
			result.setReturnValue(way);
		}
	}

	@WrapMethod(method = "removeVehicle")
	private void dragonfly$alights(Operation<Void> original) {
		Entity left = getVehicle();
		original.call();
		Walking walking = left == null ? null : Constructs.of(level).walking();
		if (walking != null) {
			walking.alights((Entity) (Object) this, left);
		}
	}

	/** Упёрлось ли существо, решают стены, а не разница путей: в гору по палубе оно тоже идёт не туда, куда просило. */
	@ModifyExpressionValue(method = "move", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/Mth;equal(DD)Z"))
	private boolean dragonfly$blocked(boolean free) {
		return dragonfly$walked() ? !dragonfly$ride.blocked() : free;
	}

	/** Стена повёрнутой конструкции гасит только ту часть скорости, что ведёт в неё. */
	@WrapOperation(method = "move", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;setDeltaMovement(DDD)V"))
	private void dragonfly$slide(Entity self, double x, double y, double z, Operation<Void> original) {
		if (dragonfly$walked()) {
			self.setDeltaMovement(dragonfly$ride.clip(self.getDeltaMovement()));
		} else {
			original.call(self, x, y, z);
		}
	}

	/** На крутом склоне не устоять: существо скользит, а не стоит. */
	@WrapOperation(method = "move", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;setOnGroundWithMovement(ZZLnet/minecraft/world/phys/Vec3;)V"))
	private void dragonfly$stands(Entity self, boolean stands, boolean blocked, Vec3 movement, Operation<Void> original) {
		if (dragonfly$walked()) {
			stands &= dragonfly$ride.grounded();
			verticalCollisionBelow = stands;
		} else if (stands && dragonfly$ride != null) {
			Walking walking = Constructs.of(level).walking();
			if (walking != null) {
				walking.landed(self);
			}
		}
		original.call(self, stands, blocked, movement);
	}

	@WrapOperation(method = "move", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/Block;updateEntityMovementAfterFallOn(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/world/entity/Entity;)V"))
	private void dragonfly$fallOn(Block block, BlockGetter world, Entity self, Operation<Void> original) {
		if (dragonfly$walked() && !dragonfly$ride.grounded()) {
			self.setDeltaMovement(dragonfly$ride.clip(self.getDeltaMovement()));
		} else {
			original.call(block, world, self);
		}
	}

	/** Опора — блок двора: по нему игра узнаёт скользкость, звук шагов и на что упало существо. */
	@Inject(method = "checkSupportingBlock", at = @At("HEAD"), cancellable = true)
	private void dragonfly$support(boolean stands, @Nullable Vec3 movement, CallbackInfo info) {
		BlockPos support = stands && dragonfly$ride != null ? Support.of((Entity) (Object) this, dragonfly$ride) : null;
		if (support != null) {
			mainSupportingBlockPos = Optional.of(support);
			onGroundNoBlocks = false;
			info.cancel();
		}
	}

	@Inject(method = "getOnPos(F)Lnet/minecraft/core/BlockPos;", at = @At("HEAD"), cancellable = true)
	private void dragonfly$onPos(float depth, CallbackInfoReturnable<BlockPos> result) {
		if (mainSupportingBlockPos.isPresent() && Yard.contains(mainSupportingBlockPos.get())) {
			result.setReturnValue(Support.below((Entity) (Object) this, mainSupportingBlockPos.get(), depth));
		}
	}

	@ModifyReturnValue(method = "isInWall", at = @At("RETURN"))
	private boolean dragonfly$smothered(boolean inWall) {
		Walking walking = inWall || noPhysics ? null : Constructs.of(level).walking();
		return walking == null ? inWall : walking.smothered((Entity) (Object) this);
	}

	/** Место в пакете отсчитано от конструкции на сервере, а у игрока она чуть позади. */
	@ModifyVariable(method = "moveOrInterpolateTo(Ljava/util/Optional;Ljava/util/Optional;Ljava/util/Optional;)V", at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private Optional<Vec3> dragonfly$seenAt(Optional<Vec3> at) {
		return level.isClientSide() ? at.map(place -> Ride.seen((Entity) (Object) this, place)) : at;
	}

	@ModifyVariable(method = "moveOrInterpolateTo(Ljava/util/Optional;Ljava/util/Optional;Ljava/util/Optional;)V", at = @At("HEAD"), argsOnly = true, ordinal = 1)
	private Optional<Float> dragonfly$seenYaw(Optional<Float> yaw) {
		return level.isClientSide() ? yaw.map(degrees -> Ride.seen((Entity) (Object) this, degrees)) : yaw;
	}

	/** Предмет или блок на лету сервер ставит на место сразу: дальше он едет с той же конструкцией, что и там. */
	@Inject(method = "moveOrInterpolateTo(Ljava/util/Optional;Ljava/util/Optional;Ljava/util/Optional;)V", at = @At("RETURN"))
	private void dragonfly$follow(Optional<Vec3> at, Optional<Float> yaw, Optional<Float> pitch, CallbackInfo info) {
		Walking walking = dragonfly$ride == null || at.isEmpty() || !level.isClientSide() ? null : Constructs.of(level).walking();
		if (walking != null && ((Entity) (Object) this).getInterpolation() == null) {
			walking.follow((Entity) (Object) this);
		}
	}
}
