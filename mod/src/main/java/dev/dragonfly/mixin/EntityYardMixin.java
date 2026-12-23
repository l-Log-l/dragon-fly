package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.entity.Touch;
import dev.dragonfly.yard.Yard;
import java.util.List;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InsideBlockEffectApplier;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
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

	// расстояние до блока двора — то, которое видно

	@Unique
	private boolean dragonfly$apart(double x) {
		return Yard.contains(x) != Yard.contains(getX());
	}

	@ModifyReturnValue(method = "distanceToSqr(DDD)D", at = @At("RETURN"))
	private double dragonfly$farPlace(double far, double x, double y, double z) {
		return dragonfly$apart(x) ? Constructs.across(level, getX(), getY(), getZ(), x, y, z) : far;
	}

	@ModifyReturnValue(method = "distanceToSqr(Lnet/minecraft/world/phys/Vec3;)D", at = @At("RETURN"))
	private double dragonfly$farPoint(double far, Vec3 at) {
		return dragonfly$apart(at.x) ? Constructs.across(level, getX(), getY(), getZ(), at.x, at.y, at.z) : far;
	}

	@ModifyReturnValue(method = "distanceTo", at = @At("RETURN"))
	private float dragonfly$farEntity(float far, Entity other) {
		return dragonfly$apart(other.getX()) ? (float) Math.sqrt(Constructs.across(level, getX(), getY(), getZ(), other.getX(), other.getY(), other.getZ())) : far;
	}

	/** Паутина, огонь и плиты конструкций действуют на того, кто в них, так же, как обычные. */
	@Inject(method = "checkInsideBlocks(Ljava/util/List;Lnet/minecraft/world/entity/InsideBlockEffectApplier$StepBasedCollector;)V", at = @At("RETURN"))
	private void dragonfly$insideConstructs(List<Entity.Movement> movements, InsideBlockEffectApplier.StepBasedCollector effects, CallbackInfo info) {
		if (!movements.isEmpty() && !Yard.contains(getX()) && isAffectedByBlocks() && !Constructs.of(level).isEmpty()) {
			Touch.blocks((Entity) (Object) this, movements.getFirst().from(), movements.getLast().to(), effects);
		}
	}
}
