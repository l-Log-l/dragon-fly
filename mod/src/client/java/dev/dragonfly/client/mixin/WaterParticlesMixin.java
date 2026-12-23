package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.dragonfly.construct.Depths;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.BubbleColumnUpParticle;
import net.minecraft.client.particle.BubbleParticle;
import net.minecraft.client.particle.DripParticle;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.WaterCurrentDownParticle;
import net.minecraft.client.particle.WaterDropParticle;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Пузыри живут, пока они в воде, а капли — пока не упали в неё: и в отсеке, и во дворе. */
@Mixin({BubbleParticle.class, BubbleColumnUpParticle.class, DripParticle.class, WaterCurrentDownParticle.class, WaterDropParticle.class})
abstract class WaterParticlesMixin extends Particle {
	private WaterParticlesMixin(ClientLevel level, double x, double y, double z) {
		super(level, x, y, z);
	}

	@ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/multiplayer/ClientLevel;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
	private FluidState dragonfly$around(FluidState world) {
		return Depths.at(level, BlockPos.containing(x, y, z), x, y, z, world);
	}
}
