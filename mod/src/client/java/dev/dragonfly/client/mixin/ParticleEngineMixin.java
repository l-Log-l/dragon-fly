package dev.dragonfly.client.mixin;

import dev.dragonfly.client.Mote;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ParticleEngine.class)
abstract class ParticleEngineMixin {
	/** Пыль из-под ног бегущего по палубе остаётся на палубе. */
	@Inject(method = "add", at = @At("HEAD"))
	private void dragonfly$board(Particle particle, CallbackInfo info) {
		Mote.of(particle).dragonfly$board();
	}
}
