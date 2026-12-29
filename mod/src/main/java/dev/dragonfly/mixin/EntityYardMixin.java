package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.entity.Course;
import dev.dragonfly.entity.Figure;
import dev.dragonfly.entity.Touch;
import dev.dragonfly.entity.Visit;
import dev.dragonfly.entity.Walking;
import dev.dragonfly.yard.Yard;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.InsideBlockEffectApplier;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Существо и двор: одно из них в мире, другое — нет. */
@Mixin(Entity.class)
abstract class EntityYardMixin {
	@Shadow
	private Level level;

	@Shadow
	public abstract double getX();

	@Shadow
	public abstract double getY();

	@Shadow
	public abstract double getZ();

	@Shadow
	protected abstract boolean isAffectedByBlocks();

	/** Рамки и картины живут во дворе вместе с блоками: при загрузке игра не должна прижимать их к краю мира. */
	@Redirect(method = "load", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/Mth;clamp(DDD)D", ordinal = 0))
	private double dragonfly$loadInYard(double x, double low, double high) {
		return Yard.contains(x) ? x : Math.clamp(x, low, high);
	}

	/** Портал стоит на корабле: грузить надо чанки вокруг корабля. */
	@ModifyVariable(method = "placePortalTicket", at = @At("HEAD"), argsOnly = true)
	private BlockPos dragonfly$portal(BlockPos pos) {
		return Constructs.place(level, pos);
	}

	/** Сиденье стоит во дворе, у своего блока, а сидит на нём существо из мира: место ему — там, где это сиденье видно. */
	@WrapOperation(method = "positionRider(Lnet/minecraft/world/entity/Entity;)V", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/entity/Entity;positionRider(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/entity/Entity$MoveFunction;)V"))
	private void dragonfly$seat(Entity self, Entity rider, Entity.MoveFunction move, Operation<Void> original) {
		if (!Yard.contains(getX()) || Visit.of(self) != null || Walking.stays(rider)) {
			original.call(self, rider, move);
			return;
		}
		Construct ship = Constructs.at(level, getX(), getZ());
		Walking walking = Constructs.of(level).walking();
		if (ship != null && walking != null) {
			walking.bench(self);
			original.call(self, rider, (Entity.MoveFunction) (who, x, y, z) -> {
				Vec3 at = Figure.feet(ship, who, new Vec3(x, y, z));
				move.accept(who, at.x, at.y, at.z);
			});
		}
	}

	// расстояние до блока двора — то, которое видно

	@Unique
	private boolean dragonfly$apart(double x, double z) {
		return Yard.apart(x, z, getX(), getZ());
	}

	@ModifyReturnValue(method = "distanceToSqr(DDD)D", at = @At("RETURN"))
	private double dragonfly$farPlace(double far, double x, double y, double z) {
		return dragonfly$apart(x, z) ? Constructs.across(level, getX(), getY(), getZ(), x, y, z) : far;
	}

	@ModifyReturnValue(method = "distanceToSqr(Lnet/minecraft/world/phys/Vec3;)D", at = @At("RETURN"))
	private double dragonfly$farPoint(double far, Vec3 at) {
		return dragonfly$apart(at.x, at.z) ? Constructs.across(level, getX(), getY(), getZ(), at.x, at.y, at.z) : far;
	}

	@ModifyReturnValue(method = "distanceTo", at = @At("RETURN"))
	private float dragonfly$farEntity(float far, Entity other) {
		return dragonfly$apart(other.getX(), other.getZ()) ? (float) Math.sqrt(Constructs.across(level, getX(), getY(), getZ(), other.getX(), other.getY(), other.getZ())) : far;
	}

	/** Предмет, на который поставили блок корабля, выбирается из него в сторону, свободную на корабле. */
	@WrapMethod(method = "moveTowardsClosestSpace")
	private void dragonfly$outOfHull(double x, double y, double z, Operation<Void> original) {
		Entity self = (Entity) (Object) this;
		Vec3 middle = new Vec3(x, y, z);
		Walking.unstick(self, () -> {
			Vec3 at = Course.local(self, middle);
			original.call(at.x, at.y, at.z);
		});
	}

	@WrapMethod(method = "fudgePositionAfterSizeChange")
	private boolean dragonfly$growAboard(EntityDimensions before, Operation<Boolean> original) {
		Walking walking = Constructs.of(level).walking();
		return walking == null ? original.call(before) : walking.grow((Entity) (Object) this, () -> original.call(before));
	}

	/** Паутина, огонь и плиты конструкций действуют на того, кто в них, так же, как обычные. */
	@Inject(method = "checkInsideBlocks(Ljava/util/List;Lnet/minecraft/world/entity/InsideBlockEffectApplier$StepBasedCollector;)V", at = @At("RETURN"))
	private void dragonfly$insideConstructs(List<Entity.Movement> movements, InsideBlockEffectApplier.StepBasedCollector effects, CallbackInfo info) {
		if (!movements.isEmpty() && !Yard.contains(getX()) && isAffectedByBlocks() && !Constructs.of(level).isEmpty()) {
			Touch.blocks((Entity) (Object) this, movements.getFirst().from(), movements.getLast().to(), effects);
		}
	}
}
