package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.construct.Depths;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(SpawnPlacements.class)
abstract class SpawnPlacementsMixin {
	/** Рыба не заводится в трюме, хотя для мира там море. */
	@ModifyReturnValue(method = "isSpawnPositionOk", at = @At("RETURN"))
	private static boolean dragonfly$notInHold(boolean fits, EntityType<?> type, LevelReader world, BlockPos pos) {
		return fits && !(world instanceof Level level && Depths.hull(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) != null);
	}
}
