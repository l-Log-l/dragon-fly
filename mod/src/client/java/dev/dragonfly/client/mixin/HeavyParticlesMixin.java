package dev.dragonfly.client.mixin;

import dev.dragonfly.client.Mote;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.BubbleParticle;
import net.minecraft.client.particle.BubblePopParticle;
import net.minecraft.client.particle.DripParticle;
import net.minecraft.client.particle.FallingDustParticle;
import net.minecraft.client.particle.FallingLeavesParticle;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.WaterDropParticle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Эти частицы падают и всплывают по-своему, мимо общего хода всех частиц. */
@Mixin({BubbleParticle.class, BubblePopParticle.class, DripParticle.class, FallingDustParticle.class, FallingLeavesParticle.class, WaterDropParticle.class})
abstract class HeavyParticlesMixin extends Particle {
	private HeavyParticlesMixin(ClientLevel level, double x, double y, double z) {
		super(level, x, y, z);
	}

	@Inject(method = "tick", at = @At("HEAD"))
	private void dragonfly$fall(CallbackInfo info) {
		Particle self = this;
		Mote.of(self).dragonfly$pull(self instanceof BubbleParticle ? -0.002 : self instanceof FallingDustParticle ? 0.003 : gravity);
	}
}
