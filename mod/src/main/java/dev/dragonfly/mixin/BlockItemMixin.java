package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Bilge;
import dev.dragonfly.construct.Depths;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(BlockItem.class)
abstract class BlockItemMixin {
	/** В залитом трюме блок встаёт под воду, но своей воды в себе не держит. А водоросль из одной воды и состоит: её там не посадить. */
	@ModifyExpressionValue(method = "place", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/item/BlockItem;getPlacementState(Lnet/minecraft/world/item/context/BlockPlaceContext;)Lnet/minecraft/world/level/block/state/BlockState;"))
	private @Nullable BlockState dragonfly$inHold(@Nullable BlockState state, @Local(ordinal = 1) BlockPlaceContext place) {
		if (state == null || !Depths.lent(place.getLevel().getFluidState(place.getClickedPos()))) {
			return state;
		}
		BlockState bare = Bilge.bare(state);
		return bare.getFluidState().isEmpty() || bare.liquid() ? bare : null;
	}
}
