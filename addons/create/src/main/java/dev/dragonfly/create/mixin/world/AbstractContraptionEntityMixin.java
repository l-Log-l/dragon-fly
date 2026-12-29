package dev.dragonfly.create.mixin.world;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.zurrtum.create.content.contraptions.AbstractContraptionEntity;
import com.zurrtum.create.content.contraptions.StructureTransform;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.Relocated;
import dev.dragonfly.create.Contraptions;
import dev.dragonfly.create.Lift;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;
import org.apache.commons.lang3.mutable.MutableInt;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Постройка на корабле живёт во дворе, а те, кто на ней стоит и сидит, — в мире. */
@Mixin(value = AbstractContraptionEntity.class, remap = false)
abstract class AbstractContraptionEntityMixin extends Entity implements Relocated {
	@Shadow
	@Final
	public Map<Entity, MutableInt> collidingEntities;

	private AbstractContraptionEntityMixin(EntityType<?> type, Level level) {
		super(type, level);
	}

	/** За что она держится и куда ей ехать, решают все вместе, когда блоки уже на месте: {@link Contraptions}. */
	@Override
	public void relocated(UnaryOperator<BlockPos> moved, Rotation turn) {
	}

	@Inject(method = "tick", at = @At("TAIL"), remap = true)
	private void dragonfly$cover(CallbackInfo info) {
		Contraptions.cover((AbstractContraptionEntity) (Object) this);
	}

	/** Стоит на лопастях — значит, едет с кораблём. */
	@Inject(method = "registerColliding", at = @At("TAIL"))
	private void dragonfly$carry(Entity standing, CallbackInfo info) {
		Construct ship = Construct.at(level(), blockPosition());
		if (ship != null) {
			ship.carry(standing);
			Lift.stands(standing);
		}
	}

	/** Собралась обратно в блоки: кто стоял на ней, встаёт на них же. */
	@WrapMethod(method = "moveCollidedEntitiesOnDisassembly")
	private void dragonfly$setDown(StructureTransform transform, Operation<Void> original) {
		Construct ship = Construct.at(level(), blockPosition());
		Runnable all = () -> original.call(transform);
		if (ship != null) {
			for (Entity standing : List.copyOf(collidingEntities.keySet())) {
				Runnable rest = all;
				all = () -> ship.among(standing, rest);
			}
		}
		all.run();
	}

	/** Согнанного с сиденья ставят рядом с ним — там, где его видно. */
	@WrapOperation(method = "handlePlayerInteraction", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;teleportTo(DDD)V", remap = true))
	private void dragonfly$ashore(Entity sitting, double x, double y, double z, Operation<Void> original) {
		Vec3 at = Construct.toWorld(level(), new Vec3(x, y, z));
		original.call(sitting, at.x, at.y, at.z);
	}

	/** Сошедшего ставят туда, где его место видно: адрес уходит и к игроку, а тот двора не знает. */
	@ModifyArg(method = "removePassenger", at = @At(value = "INVOKE", target = "Ljava/util/Optional;of(Ljava/lang/Object;)Ljava/util/Optional;"))
	private Object dragonfly$stepOff(Object place) {
		return Construct.toWorld(level(), (Vec3) place);
	}

	/** На диск она пишет седоков там, где они сидят, а сами они при этом остаются, где были. */
	@WrapMethod(method = "saveWithoutId", remap = true)
	private void dragonfly$keepRiders(ValueOutput out, Operation<Void> original) {
		List<Entity> riders = List.copyOf(getPassengers());
		List<Vec3> places = riders.stream().map(Entity::position).toList();
		original.call(out);
		if (Construct.aboard(blockPosition())) {
			for (int i = 0; i < places.size(); i++) {
				Vec3 at = places.get(i);
				riders.get(i).setPosRaw(at.x, at.y, at.z);
			}
		}
	}
}
