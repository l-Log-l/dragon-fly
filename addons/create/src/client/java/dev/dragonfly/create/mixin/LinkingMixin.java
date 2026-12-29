package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.client.content.equipment.clipboard.ClipboardValueSettingsClientHandler;
import com.zurrtum.create.client.content.kinetics.chainConveyor.ChainConveyorConnectionHandler;
import com.zurrtum.create.client.content.logistics.factoryBoard.FactoryPanelConnectionHandler;
import com.zurrtum.create.client.content.redstone.displayLink.ClickToLinkHandler;
import com.zurrtum.create.client.content.trains.track.TrackPlacementClient;
import com.zurrtum.create.client.content.trains.track.TrackTargetingClient;
import dev.dragonfly.create.Gaze;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;

/** То же, что {@link HoverMixin}, для того, что соединяют в два нажатия: цепь, рельсы, табло. */
@Mixin(value = {ChainConveyorConnectionHandler.class, ClickToLinkHandler.class, ClipboardValueSettingsClientHandler.class, FactoryPanelConnectionHandler.class,
		TrackPlacementClient.class, TrackTargetingClient.class}, remap = false)
abstract class LinkingMixin {
	@WrapMethod(method = "clientTick")
	private static void dragonfly$aboard(Minecraft mc, Operation<Void> original) {
		Gaze.at(mc, () -> original.call(mc));
	}
}
