package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.construct.Depths;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ConcretePowderBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ConcretePowderBlock.class)
abstract class ConcretePowderBlockMixin {
	/** Сухой бетон схватывается и от воды в отсеке. */
	@ModifyReturnValue(method = "touchesLiquid", at = @At("RETURN"))
	private static boolean dragonfly$inHold(boolean touches, BlockGetter world, BlockPos pos) {
		return touches || world instanceof Level level && Depths.beside(level, pos, FluidTags.WATER) != null;
	}
}
