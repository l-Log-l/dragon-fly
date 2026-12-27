package dev.dragonfly.lithium.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.yard.Yard;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.minecart.OldMinecartBehavior;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(OldMinecartBehavior.class)
abstract class OldMinecartBehaviorMixin {
	/** Едет вагонетка по рельсам корабля, во дворе, а подобрать может только тех, кто в мире. Lithium же смотрит прямо в секцию двора, где никого нет. */
	@WrapOperation(method = "pushAndPickupEntities", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/Level;getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;"))
	private List<Entity> dragonfly$aboard(Level level, @Nullable Entity except, AABB box, Predicate<? super Entity> which, Operation<List<Entity>> original) {
		return Yard.contains(box.minX) ? level.getEntities(except, box, which) : original.call(level, except, box, which);
	}
}
