package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.client.Hearing;
import dev.dragonfly.yard.Yard;
import java.util.Map;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SoundEngine.class)
abstract class SoundEngineMixin {
	@Shadow
	@Final
	private Map<SoundInstance, ChannelAccess.ChannelHandle> instanceToChannel;

	@ModifyExpressionValue(method = {"play", "tickInGameSound"}, at = @At(value = "NEW", target = "(DDD)Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 dragonfly$place(Vec3 at) {
		return Hearing.place(at);
	}

	/** Музыкальный автомат на корабле играет там, где корабль сейчас. Сдвигается звук вместе с ухом — каждый кадр: иначе он бы дрожал. */
	@Inject(method = "updateSource", at = @At("RETURN"))
	private void dragonfly$follow(Camera camera, CallbackInfo info) {
		ClientLevel level = Minecraft.getInstance().level;
		if (level == null || ClientConstructs.of(level).isEmpty()) {
			return;
		}
		for (Map.Entry<SoundInstance, ChannelAccess.ChannelHandle> playing : instanceToChannel.entrySet()) {
			SoundInstance sound = playing.getKey();
			ClientConstruct construct = Yard.contains(sound.getX()) ? ClientConstructs.of(level).at((int) sound.getX(), (int) Math.floor(sound.getZ())) : null;
			if (construct != null) {
				Vec3 at = construct.shown(sound.getX(), sound.getY(), sound.getZ());
				playing.getValue().execute(channel -> channel.setSelfPosition(at));
			}
		}
	}
}
