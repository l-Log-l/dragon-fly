package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Constructs;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Холодно на палубе или тепло, зависит от того, где и на какой высоте корабль. */
@Mixin(Biome.class)
abstract class BiomeMixin {
	@ModifyArg(method = "shouldFreeze(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;Z)Z",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/biome/Biome;warmEnoughToRain(Lnet/minecraft/core/BlockPos;I)Z"))
	private BlockPos dragonfly$freezes(BlockPos pos, @Local(argsOnly = true) LevelReader reader) {
		return reader instanceof Level level ? Constructs.place(level, pos) : pos;
	}

	@ModifyArg(method = "shouldSnow",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/biome/Biome;getPrecipitationAt(Lnet/minecraft/core/BlockPos;I)Lnet/minecraft/world/level/biome/Biome$Precipitation;"))
	private BlockPos dragonfly$snows(BlockPos pos, @Local(argsOnly = true) LevelReader reader) {
		return reader instanceof Level level ? Constructs.place(level, pos) : pos;
	}
}
