package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.construct.Blast;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Rooms;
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
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerExplosion.class)
abstract class ServerExplosionMixin {
	/** Луч взрыва слабеет даже в пустоте и дальше этого не дойдёт, радиусов. */
	@Unique
	private static final double dragonfly$REACH = 1.8;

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

	@Unique
	private List<? extends Construct> dragonfly$near = List.of();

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

	@Inject(method = "calculateExplodedPositions", at = @At("HEAD"))
	private void dragonfly$whoIsNear(CallbackInfoReturnable<List<BlockPos>> result) {
		double reach = radius * dragonfly$REACH * 2;
		dragonfly$near = Constructs.of(level).near(AABB.ofSize(center, reach, reach, reach));
	}

	/** Луч взрыва идёт и сквозь мир, и сквозь конструкции: блок двора в этой точке встречает его так же, как блок мира. */
	@WrapOperation(method = "calculateExplodedPositions", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;containing(DDD)Lnet/minecraft/core/BlockPos;"))
	private BlockPos dragonfly$through(double x, double y, double z, Operation<BlockPos> original) {
		BlockPos here = original.call(x, y, z);
		if (!dragonfly$near.isEmpty() && !level.getBlockState(here).blocksMotion()) {
			boolean sea = !level.getFluidState(here).isEmpty();
			for (Construct construct : dragonfly$near) {
				BlockPos there = BlockPos.containing(construct.toYard(x, y, z));
				// в трюме моря нет, и гасить взрыв там нечему
				if (!level.getBlockState(there).isAir() || sea && construct.room(there) != Rooms.OUT || fire && level.getBlockState(there.below()).isSolidRender()) {
					return there;
				}
			}
		}
		return here;
	}
}
