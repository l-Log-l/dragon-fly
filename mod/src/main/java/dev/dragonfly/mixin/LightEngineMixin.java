package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.yard.Yard;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.BlockLightEngine;
import net.minecraft.world.level.lighting.LightEngine;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Лампа у края корабля светит и за край его чанков. Соседних чанков во дворе нет, потому что там нет и блоков, а игра вместо недостающего
 * чанка видит глухой камень. Небу это не нужно: во дворе вокруг корабля его и так видно отовсюду.
 */
@Mixin(LightEngine.class)
abstract class LightEngineMixin {
	@Shadow
	@Final
	protected LightChunkGetter chunkSource;

	@ModifyExpressionValue(method = "getState", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/Block;defaultBlockState()Lnet/minecraft/world/level/block/state/BlockState;"))
	private BlockState dragonfly$openYard(BlockState stone, @Local(argsOnly = true) BlockPos pos) {
		return (Object) this instanceof BlockLightEngine && Yard.contains(pos) && chunkSource.getLevel() instanceof ServerLevel ? Blocks.AIR.defaultBlockState() : stone;
	}
}
