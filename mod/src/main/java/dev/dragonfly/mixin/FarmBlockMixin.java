package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.construct.Depths;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.FarmBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(FarmBlock.class)
abstract class FarmBlockMixin {
	/** Грядку на берегу поливает и вода с корабля у причала. */
	@ModifyReturnValue(method = "isNearWater", at = @At("RETURN"))
	private static boolean dragonfly$fromShip(boolean near, LevelReader reader, BlockPos pos) {
		return near || reader instanceof Level level && Depths.aboard(level, pos.offset(-4, 0, -4), pos.offset(4, 1, 4), FluidTags.WATER);
	}
}
