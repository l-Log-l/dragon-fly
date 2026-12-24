package dev.dragonfly.client.mixin;

import dev.dragonfly.client.render.Loose;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.BlockPos;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(RenderSectionRegion.class)
abstract class RenderSectionRegionMixin implements Loose.Holder {
	@Unique
	private @Nullable Loose dragonfly$loose;

	@Override
	public void dragonfly$loose(@Nullable Loose loose) {
		dragonfly$loose = loose;
	}

	/** Отсюда же берут блоки для всех секций мира, поэтому здесь — одна проверка и ни одного нового объекта. */
	@ModifyVariable(method = "getBlockState", at = @At("HEAD"), argsOnly = true)
	private BlockPos dragonfly$asked(BlockPos pos) {
		if (dragonfly$loose != null) {
			dragonfly$loose.asked(pos);
		}
		return pos;
	}
}
