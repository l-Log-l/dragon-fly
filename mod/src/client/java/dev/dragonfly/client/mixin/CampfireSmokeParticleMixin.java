package dev.dragonfly.client.mixin;

import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.CampfireSmokeParticle;
import net.minecraft.client.particle.Particle;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CampfireSmokeParticle.class)
abstract class CampfireSmokeParticleMixin extends Particle {
	private CampfireSmokeParticleMixin(ClientLevel level, double x, double y, double z) {
		super(level, x, y, z);
	}

	/** Дым костра поднимается сам, куда бы ни кренилась палуба. */
	@Inject(method = "<init>", at = @At("TAIL"))
	private void dragonfly$rise(CallbackInfo info) {
		Construct construct = Constructs.at(level, x, z);
		if (construct != null) {
			Vec3 way = construct.frame().turnIn(new Vec3(xd, yd, zd));
			xd = way.x;
			yd = way.y;
			zd = way.z;
		}
	}
}
