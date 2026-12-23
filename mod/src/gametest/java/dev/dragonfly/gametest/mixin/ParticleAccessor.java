package dev.dragonfly.gametest.mixin;

import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Particle.class)
public interface ParticleAccessor {
	@Accessor("x")
	double dragonfly$x();

	@Accessor("y")
	double dragonfly$y();

	@Accessor("z")
	double dragonfly$z();
}
