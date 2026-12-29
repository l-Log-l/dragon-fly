package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Figure;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.entity.Visit;
import dev.dragonfly.entity.Walking;
import dev.dragonfly.yard.Yard;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Существо среди блоков корабля: игра ставит его в кровать, из кровати, из лодки и спрашивает, кого ему видно. */
@Mixin(LivingEntity.class)
abstract class LivingEntityYardMixin extends Entity {
	private LivingEntityYardMixin(EntityType<?> type, Level level) {
		super(type, level);
	}

	@Shadow
	public abstract Optional<BlockPos> getSleepingPos();

	/** Кровать во дворе, а спит он в мире. */
	@WrapOperation(method = "setPosToBed", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;setPos(DDD)V"))
	private void dragonfly$lieDown(LivingEntity self, double x, double y, double z, Operation<Void> original) {
		Construct construct = Constructs.at(level(), x, z);
		if (construct == null) {
			original.call(self, x, y, z);
			return;
		}
		Visit visit = Visit.of(self);
		if (visit != null) {
			visit.close();
		}
		Vec3 at = Figure.feet(construct, self, new Vec3(x, y, z));
		original.call(self, at.x, at.y, at.z);
		Walking walking = Constructs.of(level()).walking();
		if (walking != null) {
			walking.placed(self);
		}
	}

	@WrapMethod(method = "stopSleeping")
	private void dragonfly$getUp(Operation<Void> original) {
		BlockPos bed = getSleepingPos().orElse(null);
		try (Visit visit = bed == null ? null : Visit.reach(this, bed)) {
			original.call();
		}
	}

	// и свои глаза, и чужая голова у нависшей стены — перед ней

	@ModifyExpressionValue(method = "hasLineOfSight(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/level/ClipContext$Block;Lnet/minecraft/world/level/ClipContext$Fluid;D)Z",
			at = @At(value = "NEW", ordinal = 0, target = "(DDD)Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 dragonfly$ownEyes(Vec3 eye) {
		return Figure.eyes(this, eye, getEyeHeight());
	}

	@ModifyExpressionValue(method = "hasLineOfSight(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/level/ClipContext$Block;Lnet/minecraft/world/level/ClipContext$Fluid;D)Z",
			at = @At(value = "NEW", ordinal = 1, target = "(DDD)Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 dragonfly$itsHead(Vec3 head, Entity target) {
		return Figure.eyes(target, head, head.y - target.getY());
	}

	/** Лодку под игроком разбило ударом. Где он сейчас, знает только его клиент: сервер вернул бы его назад, внутрь корпуса. */
	@WrapMethod(method = "dismountVehicle")
	private void dragonfly$wrecked(Entity vehicle, Operation<Void> original) {
		if (!vehicle.isRemoved() || !((Object) this instanceof ServerPlayer player) || ServerConstructs.of(player.level()).flesh().struckBy(player) == null) {
			original.call(vehicle);
		}
	}

	/** Сиденья уже нет, и встают там, где сидели, но не ниже его. Сиденье стояло во дворе, и высота там своя. */
	@WrapOperation(method = "dismountVehicle", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getY()D"))
	private double dragonfly$seatHeight(Entity vehicle, Operation<Double> original) {
		if (!Yard.contains(vehicle.getX()) || Yard.contains(getX())) {
			return original.call(vehicle);
		}
		Vec3 seat = Constructs.toWorld(level(), vehicle.position());
		return Yard.contains(seat.x) ? getY() : seat.y;
	}

	/** Место, куда выйти, ищется на той же палубе, где стоит транспорт; нет такого — рядом в мире. */
	@WrapOperation(method = "dismountVehicle", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/entity/Entity;getDismountLocationForPassenger(Lnet/minecraft/world/entity/LivingEntity;)Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 dragonfly$stepOut(Entity vehicle, LivingEntity self, Operation<Vec3> original) {
		Construct host = Ride.host(vehicle);
		if (host == null) {
			return original.call(vehicle, self);
		}
		// сиденье и лифт живут во дворе и в мире места не назовут
		boolean lives = Yard.contains(vehicle.getX()) && Visit.of(vehicle) == null;
		Vec3 place;
		boolean nowhere;
		try (Visit parked = Visit.stand(vehicle, host); Visit rider = Visit.stand(self, host)) {
			place = original.call(vehicle, self);
			nowhere = !lives && place.x == vehicle.getX() && place.z == vehicle.getZ();
		}
		if (!nowhere) {
			return Yard.contains(place.x) ? Figure.feet(host, self, place) : place;
		}
		// вагонетку на рельсах корабля ускоритель высаживает, пока она сама в гостях
		Vec3[] ashore = {null};
		Visit.outside(level(), () -> ashore[0] = original.call(vehicle, self));
		return ashore[0];
	}
}
