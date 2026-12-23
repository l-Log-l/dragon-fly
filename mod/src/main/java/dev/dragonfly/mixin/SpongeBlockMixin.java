package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.construct.Bilge;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.SpongeBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(SpongeBlock.class)
abstract class SpongeBlockMixin {
	@ModifyReturnValue(method = "removeWaterBreadthFirstSearch", at = @At("RETURN"))
	private boolean dragonfly$fromHold(boolean absorbed, Level level, BlockPos pos) {
		return Bilge.soak(level, pos) | absorbed;
	}
}
