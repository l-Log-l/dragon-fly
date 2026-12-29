package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.client.content.kinetics.turntable.TurntableHandler;
import dev.dragonfly.api.Construct;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;

/** Стоит ли он на поворотном столе, видно среди блоков корабля. */
@Mixin(value = TurntableHandler.class, remap = false)
abstract class TurntableHandlerMixin {
	@WrapMethod(method = "gameRenderFrame")
	private static void dragonfly$aboard(Minecraft mc, Operation<Void> original) {
		Construct ship = mc.player == null || mc.level == null ? null : Construct.under(mc.player);
		if (ship == null) {
			original.call(mc);
		} else {
			ship.among(mc.player, () -> original.call(mc));
		}
	}
}
