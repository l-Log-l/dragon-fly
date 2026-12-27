package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.client.ClientConstructs;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Блоков, ставших кораблём, здесь уже нет, но на экране они ещё стоят, — тогда прежним остаётся и свет. */
@Mixin(LevelChunk.class)
abstract class LevelChunkMixin {
	@Shadow
	@Final
	Level level;

	@Unique
	private boolean dragonfly$keepsLight(BlockPos pos) {
		return level instanceof ClientLevel client && ClientConstructs.of(client).swaps().keepsLight(pos);
	}

	@WrapOperation(method = "setBlockState", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/lighting/LevelLightEngine;checkBlock(Lnet/minecraft/core/BlockPos;)V"))
	private void dragonfly$changed(LevelLightEngine light, BlockPos pos, Operation<Void> original) {
		if (!dragonfly$keepsLight(pos)) {
			original.call(light, pos);
		}
	}

	@WrapOperation(method = "setBlockState", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/lighting/LevelLightEngine;updateSectionStatus(Lnet/minecraft/core/BlockPos;Z)V"))
	private void dragonfly$emptied(LevelLightEngine light, BlockPos pos, boolean empty, Operation<Void> original) {
		if (!empty || !dragonfly$keepsLight(pos)) {
			original.call(light, pos, empty);
		}
	}
}
