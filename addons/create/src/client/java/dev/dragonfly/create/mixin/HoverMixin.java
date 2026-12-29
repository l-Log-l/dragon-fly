package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.client.catnip.placement.PlacementClient;
import com.zurrtum.create.client.content.contraptions.chassis.ChassisRangeDisplay;
import com.zurrtum.create.client.content.decoration.girder.GirderWrenchBehaviorHandler;
import com.zurrtum.create.client.content.kinetics.KineticDebugger;
import com.zurrtum.create.client.content.kinetics.belt.item.BeltConnectorHandler;
import com.zurrtum.create.client.content.kinetics.mechanicalArm.ArmInteractionPointHandler;
import com.zurrtum.create.client.content.logistics.depot.EjectorTargetHandler;
import com.zurrtum.create.client.content.logistics.packagePort.PackagePortTargetSelectionHandler;
import com.zurrtum.create.client.content.logistics.tableCloth.TableClothOverlayRenderer;
import com.zurrtum.create.client.content.redstone.link.LinkRenderer;
import com.zurrtum.create.client.foundation.blockEntity.behaviour.edgeInteraction.EdgeInteractionRenderer;
import com.zurrtum.create.client.foundation.blockEntity.behaviour.filtering.FilteringRenderer;
import com.zurrtum.create.client.foundation.blockEntity.behaviour.scrollValue.ScrollValueRenderer;
import dev.dragonfly.create.Gaze;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;

/** Раз в тик Create смотрит, что под прицелом: окошко с числом, фильтр, частота, место для вала. */
@Mixin(value = {ArmInteractionPointHandler.class, BeltConnectorHandler.class, ChassisRangeDisplay.class, EdgeInteractionRenderer.class, EjectorTargetHandler.class,
		FilteringRenderer.class, GirderWrenchBehaviorHandler.class, KineticDebugger.class, LinkRenderer.class, PackagePortTargetSelectionHandler.class, PlacementClient.class,
		ScrollValueRenderer.class, TableClothOverlayRenderer.class}, remap = false)
abstract class HoverMixin {
	@WrapMethod(method = "tick")
	private static void dragonfly$aboard(Minecraft mc, Operation<Void> original) {
		Gaze.at(mc, () -> original.call(mc));
	}
}
