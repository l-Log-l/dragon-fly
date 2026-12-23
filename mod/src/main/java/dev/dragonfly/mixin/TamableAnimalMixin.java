package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.entity.Course;
import dev.dragonfly.entity.Walking;
import dev.dragonfly.yard.Yard;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Отставший питомец переносится к хозяину на палубу, хоть корабль и в небе. */
@Mixin(TamableAnimal.class)
abstract class TamableAnimalMixin extends Animal {
	private TamableAnimalMixin(EntityType<? extends Animal> type, Level level) {
		super(type, level);
	}

	@WrapOperation(method = "tryToTeleportToOwner", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;blockPosition()Lnet/minecraft/core/BlockPos;"))
	private BlockPos dragonfly$onDeck(LivingEntity owner, Operation<BlockPos> original) {
		return Course.place(owner);
	}

	/** Поместится ли он там. Игра сдвигает его коробку на разность клеток, а они могут быть с разных сеток. */
	@WrapOperation(method = "canTeleportTo", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/AABB;move(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/AABB;"))
	private AABB dragonfly$there(AABB box, BlockPos by, Operation<AABB> original, @Local(argsOnly = true) BlockPos pos) {
		return Yard.contains(pos) || Yard.contains(blockPosition()) ? getDimensions(getPose()).makeBoundingBox(Vec3.atBottomCenterOf(pos)) : original.call(box, by);
	}

	@Inject(method = "maybeTeleportTo", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/TamableAnimal;snapTo(DDDFF)V", shift = At.Shift.AFTER))
	private void dragonfly$aboard(int x, int y, int z, CallbackInfoReturnable<Boolean> info) {
		Walking walking = Constructs.of(level()).walking();
		if (walking != null) {
			walking.release(this);
			walking.placed(this);
		}
	}
}
