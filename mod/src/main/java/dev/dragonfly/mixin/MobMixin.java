package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.construct.Sky;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Mob.class)
abstract class MobMixin extends LivingEntity {
	private MobMixin(EntityType<? extends LivingEntity> type, Level level) {
		super(type, level);
	}

	/** Зомби в каюте не горит, даже если стоит у самого борта: спрашивают о нём самом, а не о клетке мира, в которую он попал. */
	@WrapOperation(method = "isSunBurnTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;canSeeSky(Lnet/minecraft/core/BlockPos;)Z"))
	private boolean dragonfly$burns(Level level, BlockPos pos, Operation<Boolean> original) {
		return Sky.plain(level, pos) ? original.call(level, pos) : Sky.open(level, getX(), getEyeY(), getZ());
	}
}
