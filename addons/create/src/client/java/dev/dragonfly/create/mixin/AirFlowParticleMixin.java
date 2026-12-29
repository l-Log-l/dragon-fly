package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.client.infrastructure.particle.AirFlowParticle;
import com.zurrtum.create.content.kinetics.fan.IAirCurrentSource;
import dev.dragonfly.api.Construct;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SimpleAnimatedParticle;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** За бортом струю вентилятора видно так же, как и на палубе. */
@Mixin(value = AirFlowParticle.class, remap = false)
abstract class AirFlowParticleMixin extends SimpleAnimatedParticle {
	@Shadow
	@Final
	private IAirCurrentSource source;

	private AirFlowParticleMixin(ClientLevel level, double x, double y, double z, SpriteSet sprites, float pull) {
		super(level, x, y, z, sprites, pull);
	}

	/** Частица, которая ушла от корабля, живёт в мире, а вентилятор её — во дворе: пока он её несёт, и она там. */
	@WrapMethod(method = "tick", remap = true)
	private void dragonfly$overboard(Operation<Void> original) {
		Construct ship = source == null || Construct.aboard(BlockPos.containing(x, y, z)) ? null : Construct.at(level, source.getAirCurrentPos());
		if (ship == null) {
			original.call();
			return;
		}
		Vec3 was = new Vec3(x, y, z), here = ship.toYard(was);
		setPos(here.x, here.y, here.z);
		original.call();
		Vec3 now = ship.toWorld(new Vec3(x, y, z));
		setPos(now.x, now.y, now.z);
		xo = was.x;
		yo = was.y;
		zo = was.z;
	}
}
