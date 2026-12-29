package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.zurrtum.create.client.content.kinetics.chainConveyor.ChainConveyorInteractionHandler;
import dev.dragonfly.create.Frames;
import dev.dragonfly.create.Gaze;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Цепь между колёсами — не блок: её ловят взглядом. */
@Mixin(value = ChainConveyorInteractionHandler.class, remap = false)
abstract class ChainConveyorInteractionHandlerMixin {
	@Shadow
	public static BlockPos selectedLift;

	@WrapMethod(method = "clientTick")
	private static void dragonfly$aboard(Minecraft mc, Operation<Void> original) {
		Gaze.around(mc, () -> {
			original.call(mc);
			return selectedLift != null;
		});
	}

	@WrapMethod(method = "drawCustomBlockSelection")
	private static void dragonfly$drawn(PoseStack poses, MultiBufferSource buffer, Vec3 camera, Operation<Void> original) {
		if (selectedLift != null) {
			Frames.draw(Minecraft.getInstance(), poses, camera, Vec3.atCenterOf(selectedLift), eye -> original.call(poses, buffer, eye));
		}
	}
}
