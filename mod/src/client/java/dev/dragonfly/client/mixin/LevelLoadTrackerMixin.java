package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.client.ClientConstructs;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Util;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Появление в мире: игра ждёт блоков под игроком, а под ним может быть корабль. */
@Mixin(targets = "net.minecraft.client.multiplayer.LevelLoadTracker$WaitingForPlayerChunk")
abstract class LevelLoadTrackerMixin {
	@Shadow
	@Final
	private LocalPlayer player;
	@Shadow
	@Final
	private ClientLevel level;
	@Shadow
	@Final
	private long timeoutAfter;

	@ModifyReturnValue(method = "isReady", at = @At("RETURN"))
	private boolean dragonfly$shipIsHere(boolean ready) {
		return ready && (Util.getMillis() > timeoutAfter || ClientConstructs.of(level).ready(player));
	}
}
