package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Walking;
import dev.dragonfly.yard.Yard;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Поводок между теми, кто движется вместе с разными кораблями или стоит на земле. */
@Mixin(Leashable.class)
interface LeashableMixin {
	/** Скорости в игре отсчитаны от опоры; натяжению нужна настоящая разница. */
	@WrapOperation(method = "checkElasticInteractions", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Leashable;getHolderMovement(Lnet/minecraft/world/entity/Entity;)Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 dragonfly$apart(Entity holder, Operation<Vec3> original) {
		return original.call(holder).add(Walking.drift(holder)).subtract(Walking.drift((Entity) this));
	}

	@WrapOperation(method = "checkElasticInteractions", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;addDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V"))
	private void dragonfly$tug(Entity self, Vec3 pull, Operation<Void> original, @Local(argsOnly = true) Entity holder) {
		original.call(self, pull);
		Walking walking = Constructs.of(self.level()).walking();
		if (walking != null) {
			walking.tug(self, holder, pull);
		}
	}

	/** Забор на корабле, который ещё не загружен: поводок его дождётся. А если корабля больше нет — упадёт. */
	@Inject(method = "restoreLeashFromSave", at = @At("HEAD"), cancellable = true)
	private static void dragonfly$waitForShip(Entity entity, Leashable.LeashData leash, CallbackInfo info) {
		BlockPos fence = leash.delayedLeashInfo == null ? null : leash.delayedLeashInfo.right().orElse(null);
		if (fence == null || !Yard.contains(fence) || !(entity.level() instanceof ServerLevel level) || Constructs.at(level, fence) != null && level.isLoaded(fence)) {
			return;
		}
		if (!ServerConstructs.of(level).knows(Yard.plot(fence.getX(), fence.getZ()))) {
			leash.delayedLeashInfo = null;
			entity.spawnAtLocation(level, Items.LEAD);
			((Leashable) entity).setLeashData(null);
		}
		info.cancel();
	}
}
