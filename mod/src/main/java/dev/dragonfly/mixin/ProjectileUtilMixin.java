package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Sight;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Прицел, стрела и копьё встречают не только существ мира, но и тех, кто живёт во дворе: рамки и картины конструкций. */
@Mixin(ProjectileUtil.class)
abstract class ProjectileUtilMixin {
	@Unique
	private static EntityHitResult dragonfly$inWorld(Construct construct, EntityHitResult hit) {
		return new EntityHitResult(hit.getEntity(), construct.toWorld(hit.getLocation()));
	}

	@WrapMethod(method = "getEntityHitResult(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;D)Lnet/minecraft/world/phys/EntityHitResult;")
	private static @Nullable EntityHitResult dragonfly$aim(Entity who, Vec3 from, Vec3 to, AABB space, Predicate<Entity> matching, double far, Operation<EntityHitResult> original) {
		EntityHitResult found = original.call(who, from, to, space, matching, far);
		for (Construct construct : Sight.among(who.level(), from, space)) {
			Vec3 start = construct.toYard(from), end = construct.toYard(to);
			EntityHitResult own = original.call(who, start, end, new AABB(start, end).inflate(1), matching, found == null ? far : from.distanceToSqr(found.getLocation()));
			if (own != null) {
				found = dragonfly$inWorld(construct, own);
			}
		}
		return found;
	}

	@WrapMethod(method = "getEntityHitResult(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;F)Lnet/minecraft/world/phys/EntityHitResult;")
	private static @Nullable EntityHitResult dragonfly$hit(Level level, Entity who, Vec3 from, Vec3 to, AABB space, Predicate<Entity> matching, float margin, Operation<EntityHitResult> original) {
		EntityHitResult found = original.call(level, who, from, to, space, matching, margin);
		double far = found == null ? Double.MAX_VALUE : from.distanceToSqr(found.getLocation());
		for (Construct construct : Sight.among(level, from, space)) {
			Vec3 start = Sight.from(construct, who, from), end = construct.toYard(to);
			EntityHitResult own = original.call(level, who, start, end, new AABB(start, end).inflate(1), matching, margin);
			if (own != null && start.distanceToSqr(own.getLocation()) < far) {
				far = start.distanceToSqr(own.getLocation());
				found = dragonfly$inWorld(construct, own);
			}
		}
		return found;
	}

	@WrapMethod(method = "getManyEntityHitResult(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;FLnet/minecraft/world/level/ClipContext$Block;Z)Ljava/util/Collection;")
	private static Collection<EntityHitResult> dragonfly$pierce(Level level, Entity who, Vec3 from, Vec3 to, AABB space, Predicate<Entity> matching, float margin, ClipContext.Block clip, boolean inside, Operation<Collection<EntityHitResult>> original) {
		Collection<EntityHitResult> found = original.call(level, who, from, to, space, matching, margin, clip, inside);
		List<? extends Construct> near = Sight.among(level, from, space);
		if (near.isEmpty()) {
			return found;
		}
		List<EntityHitResult> all = new ArrayList<>(found);
		for (Construct construct : near) {
			Vec3 start = Sight.from(construct, who, from), end = construct.toYard(to);
			for (EntityHitResult own : original.call(level, who, start, end, new AABB(start, end).inflate(1), matching, margin, clip, inside)) {
				all.add(dragonfly$inWorld(construct, own));
			}
		}
		return all;
	}
}
