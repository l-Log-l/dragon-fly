package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.construct.Depths;
import dev.dragonfly.yard.Yard;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.SpawnPlacementTypes;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(SpawnPlacements.class)
abstract class SpawnPlacementsMixin {
	/** Рыба не заводится в трюме, хотя для мира там море. А в залитом трюме вода, хотя блоков её нет, — и сухопутные не заводятся в нём. */
	@ModifyReturnValue(method = "isSpawnPositionOk", at = @At("RETURN"))
	private static boolean dragonfly$inHold(boolean fits, EntityType<?> type, LevelReader world, BlockPos pos) {
		if (!fits || !(world instanceof Level level)) {
			return fits;
		}
		if (Yard.contains(pos)) {
			return SpawnPlacements.getPlacementType(type) != SpawnPlacementTypes.ON_GROUND || level.getFluidState(pos).isEmpty();
		}
		return Depths.hull(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) == null;
	}
}
