package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.construct.Storm;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Молния ударила в корабль: и громоотвод, и медь, и пожар — в его блоках. */
@Mixin(LightningBolt.class)
abstract class LightningBoltMixin extends Entity {
	private LightningBoltMixin(EntityType<?> type, Level level) {
		super(type, level);
	}

	@ModifyReturnValue(method = "getStrikePosition", at = @At("RETURN"))
	private BlockPos dragonfly$struck(BlockPos world) {
		return Storm.struck(level(), position(), world);
	}

	@ModifyExpressionValue(method = "spawnFire", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LightningBolt;blockPosition()Lnet/minecraft/core/BlockPos;"))
	private BlockPos dragonfly$fire(BlockPos world) {
		return Storm.fire(level(), position(), world);
	}
}
