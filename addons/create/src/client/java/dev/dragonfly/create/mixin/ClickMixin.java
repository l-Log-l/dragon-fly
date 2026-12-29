package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.client.content.kinetics.chainConveyor.ChainConveyorConnectionHandler;
import com.zurrtum.create.client.content.logistics.factoryBoard.FactoryPanelConnectionHandler;
import dev.dragonfly.create.Gaze;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;

/** И нажатие, которое Create разбирает раньше игры. */
@Mixin(value = {ChainConveyorConnectionHandler.class, FactoryPanelConnectionHandler.class}, remap = false)
abstract class ClickMixin {
	@WrapMethod(method = "onRightClick")
	private static boolean dragonfly$click(Minecraft mc, Operation<Boolean> original) {
		return Gaze.ask(mc, () -> original.call(mc));
	}
}
