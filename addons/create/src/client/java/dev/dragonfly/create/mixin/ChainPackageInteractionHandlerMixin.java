package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.client.content.kinetics.chainConveyor.ChainPackageInteractionHandler;
import dev.dragonfly.create.Gaze;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;

/** Посылку снимают прямо с цепи. */
@Mixin(value = ChainPackageInteractionHandler.class, remap = false)
abstract class ChainPackageInteractionHandlerMixin {
	@WrapMethod(method = "onUse")
	private static boolean dragonfly$aboard(Minecraft mc, Operation<Boolean> original) {
		return Gaze.around(mc, () -> original.call(mc));
	}
}
