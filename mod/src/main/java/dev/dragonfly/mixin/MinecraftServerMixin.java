package dev.dragonfly.mixin;

import dev.dragonfly.construct.ServerConstructs;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
abstract class MinecraftServerMixin {
	@Shadow
	public abstract Iterable<ServerLevel> getAllLevels();

	/** Раньше пакетов: игрок в них уже стоит на конструкции там, где она теперь. */
	@Inject(method = "processPacketsAndTick", at = @At("HEAD"))
	private void dragonfly$settle(boolean sprinting, CallbackInfo info) {
		long now = System.nanoTime();
		for (ServerLevel level : getAllLevels()) {
			ServerConstructs.of(level).settle(now);
		}
	}
}
