package dev.dragonfly.mixin;

import dev.dragonfly.construct.Constructs;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.util.ParticleUtils;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ParticleUtils.class)
abstract class ParticleUtilsMixin {
	/** Листья и пыль сыплются с той стороны блока, которая внизу на самом деле. */
	@Inject(method = "spawnParticleBelow", at = @At("HEAD"), cancellable = true)
	private static void dragonfly$under(Level level, BlockPos pos, RandomSource random, ParticleOptions particle, CallbackInfo info) {
		Direction down = Constructs.down(level, pos);
		if (down != Direction.DOWN) {
			ParticleUtils.spawnParticleOnFace(level, pos, down, particle, Vec3.ZERO, 0.55);
			info.cancel();
		}
	}
}
