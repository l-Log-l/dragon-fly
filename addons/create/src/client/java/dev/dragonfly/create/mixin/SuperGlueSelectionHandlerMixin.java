package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.client.content.contraptions.glue.SuperGlueSelectionHandler;
import dev.dragonfly.create.Gaze;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;

/** Клей на корабле видно, и мажут его там же. */
@Mixin(value = SuperGlueSelectionHandler.class, remap = false)
abstract class SuperGlueSelectionHandlerMixin {
	@WrapMethod(method = "tick")
	private void dragonfly$aboard(Minecraft mc, Operation<Void> original) {
		Gaze.nearby(mc, () -> original.call(mc));
	}

	@WrapMethod(method = "onMouseInput")
	private boolean dragonfly$click(Minecraft mc, boolean attack, Operation<Boolean> original) {
		return Gaze.ask(mc, () -> original.call(mc, attack));
	}
}
