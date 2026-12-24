package dev.dragonfly.mixin;

import dev.dragonfly.construct.Stowaways;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LocalMobCapCalculator;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(LocalMobCapCalculator.class)
abstract class LocalMobCapCalculatorMixin {
	@Shadow
	@Final
	private ChunkMap chunkMap;

	/** Рядом с чанком корабля — те игроки, кто рядом с самим кораблём. */
	@ModifyVariable(method = "getPlayersNear", at = @At("HEAD"), argsOnly = true)
	private ChunkPos dragonfly$over(ChunkPos chunk) {
		return Stowaways.over(chunkMap.level, chunk);
	}
}
