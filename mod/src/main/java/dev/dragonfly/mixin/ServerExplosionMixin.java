package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.construct.Blast;
import dev.dragonfly.construct.Burst;
import dev.dragonfly.entity.Aboard;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerExplosion.class)
abstract class ServerExplosionMixin {
	@Shadow
	@Final
	private ServerLevel level;
	@Shadow
	@Final
	private Vec3 center;
	@Shadow
	@Final
	private float radius;
	@Shadow
	@Final
	private boolean fire;
	@Shadow
	@Final
	private @Nullable Entity source;
	@Shadow
	@Final
	private ExplosionDamageCalculator damageCalculator;

	/** Сколько клеток задел взрыв, если лучи прошли мы. */
	@Unique
	private int dragonfly$broken = -1;

	/** Рамки и картины конструкций взрыв срывает, как и любые другие. */
	@ModifyExpressionValue(method = "hurtEntities", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/server/level/ServerLevel;getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;"))
	private List<Entity> dragonfly$frames(List<Entity> near) {
		double reach = radius * 4 + 2;
		List<Entity> all = new ArrayList<>(near);
		Aboard.fixed(level, AABB.ofSize(center, reach, reach, reach), all::add);
		return all;
	}

	/** Конструкции взрыв толкает тогда же, когда и существ: их блоки ещё целы. */
	@Inject(method = "hurtEntities", at = @At("HEAD"))
	private void dragonfly$push(CallbackInfo info) {
		Blast.push(level, center, radius, source == null ? 1 : damageCalculator.getKnockbackMultiplier(source));
	}

	/** Луч взрыва идёт и сквозь мир, и сквозь конструкции: блок двора в этой точке встречает его так же, как блок мира. */
	@WrapMethod(method = "calculateExplodedPositions")
	private List<BlockPos> dragonfly$through(Operation<List<BlockPos>> original) {
		List<BlockPos> broken = Burst.broken((ServerExplosion) (Object) this, level, fire, damageCalculator);
		dragonfly$broken = broken == null ? -1 : broken.size();
		return broken == null ? original.call() : broken;
	}

	/** По этому числу игрок видит, сколько летит обломков. Другой мод мог вести свой счёт, а наших лучей в нём нет. */
	@ModifyReturnValue(method = "explode", at = @At("RETURN"))
	private int dragonfly$count(int count) {
		return dragonfly$broken < 0 ? count : dragonfly$broken;
	}
}
