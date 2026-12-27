package dev.dragonfly.gametest.mixin;

import dev.dragonfly.gametest.WreckTest;
import net.minecraft.world.level.ServerExplosion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Проверкам видно, сколько было взрывов и каких. */
@Mixin(ServerExplosion.class)
abstract class ServerExplosionMixin {
	@Inject(method = "explode", at = @At("HEAD"))
	private void dragonfly$count(CallbackInfoReturnable<Integer> blocks) {
		WreckTest.BURSTS.add((ServerExplosion) (Object) this);
	}
}
