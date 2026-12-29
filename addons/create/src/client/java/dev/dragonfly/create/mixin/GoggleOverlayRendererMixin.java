package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.zurrtum.create.client.content.equipment.goggles.GoggleOverlayRenderer;
import dev.dragonfly.create.Scales;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Очки, глядя на винт корабля, говорят и о корабле. */
@Mixin(value = GoggleOverlayRenderer.class, remap = false)
abstract class GoggleOverlayRendererMixin {
	@ModifyExpressionValue(method = "renderOverlay", at = @At(value = "INVOKE", target = "Lcom/zurrtum/create/client/api/goggles/IHaveGoggleInformation;addToGoggleTooltip"))
	private static boolean dragonfly$ship(boolean told, Minecraft mc, @Local(ordinal = 0) List<Component> tooltip) {
		return Scales.tell(mc.level, GoggleOverlayRenderer.lastHovered, tooltip) || told;
	}
}
