package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.dragonfly.client.Hearing;
import net.minecraft.client.gui.components.SubtitleOverlay;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(SubtitleOverlay.class)
abstract class SubtitleOverlayMixin {
	/** Субтитры показывают, с какой стороны звук. */
	@ModifyExpressionValue(method = "onPlaySound", at = @At(value = "NEW", target = "(DDD)Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 dragonfly$place(Vec3 at) {
		return Hearing.place(at);
	}
}
