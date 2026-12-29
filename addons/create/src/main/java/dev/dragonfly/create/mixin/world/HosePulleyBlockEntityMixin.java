package dev.dragonfly.create.mixin.world;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.zurrtum.create.content.fluids.hosePulley.HosePulleyBlockEntity;
import com.zurrtum.create.content.kinetics.base.KineticBlockEntity;
import dev.dragonfly.create.Overboard;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Шланг с корабля спускается до самой земли или моря. */
@Mixin(value = HosePulleyBlockEntity.class, remap = false)
abstract class HosePulleyBlockEntityMixin extends KineticBlockEntity {
	private HosePulleyBlockEntityMixin(BlockEntityType<?> type, BlockPos pos, BlockState state) {
		super(type, pos, state);
	}

	@ModifyExpressionValue(method = {"onSpeedChanged", "tick", "lazyTick"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;below(I)Lnet/minecraft/core/BlockPos;", remap = true))
	private BlockPos dragonfly$overboard(BlockPos cell) {
		return Overboard.at(level, cell);
	}
}
