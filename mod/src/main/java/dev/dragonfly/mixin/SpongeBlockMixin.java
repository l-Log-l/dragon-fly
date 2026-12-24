package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.construct.Bilge;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.SpongeBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(SpongeBlock.class)
abstract class SpongeBlockMixin {
	@Shadow
	private boolean removeWaterBreadthFirstSearch(Level level, BlockPos start) {
		throw new AssertionError();
	}

	/** Губка на корабле вбирает и натёкшее в трюм, и море, которого коснулась. */
	@ModifyReturnValue(method = "removeWaterBreadthFirstSearch", at = @At("RETURN"))
	private boolean dragonfly$aboard(boolean absorbed, Level level, BlockPos pos) {
		return Bilge.soak(level, pos, sea -> removeWaterBreadthFirstSearch(level, sea)) | absorbed;
	}
}
