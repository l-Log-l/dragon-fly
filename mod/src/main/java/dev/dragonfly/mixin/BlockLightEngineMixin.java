package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import dev.dragonfly.construct.ServerConstructs;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.LightChunk;
import net.minecraft.world.level.lighting.BlockLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Место новой конструкции пусто, и светиться там нечему, а искать нельзя: сервер, не дожидаясь света, уже ставит туда блоки. */
@Mixin(BlockLightEngine.class)
abstract class BlockLightEngineMixin {
	@WrapWithCondition(method = "propagateLightSources", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LightChunk;findBlockLightSources(Ljava/util/function/BiConsumer;)V"))
	private boolean dragonfly$nothingYet(LightChunk chunk, BiConsumer<BlockPos, BlockState> consumer) {
		return !(chunk instanceof ImposterProtoChunk empty && empty.getWrapped().getLevel() instanceof ServerLevel level && ServerConstructs.untouched(level, empty.getPos()));
	}
}
