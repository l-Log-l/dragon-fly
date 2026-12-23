package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.client.Mote;
import net.minecraft.client.Camera;
import net.minecraft.client.particle.QuadParticleGroup;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.state.QuadParticleRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(QuadParticleGroup.class)
abstract class QuadParticleGroupMixin {
	@WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/particle/SingleQuadParticle;extract(Lnet/minecraft/client/renderer/state/QuadParticleRenderState;Lnet/minecraft/client/Camera;F)V"))
	private void dragonfly$draw(SingleQuadParticle particle, QuadParticleRenderState state, Camera camera, float part, Operation<Void> original) {
		Mote mote = Mote.of(particle);
		if (!mote.dragonfly$show(part)) {
			original.call(particle, state, camera, part);
			return;
		}
		try {
			original.call(particle, state, camera, part);
		} finally {
			mote.dragonfly$hide();
		}
	}
}
