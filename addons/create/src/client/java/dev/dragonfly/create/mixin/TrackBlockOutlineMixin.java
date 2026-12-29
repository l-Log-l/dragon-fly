package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.zurrtum.create.client.content.trains.track.TrackBlockOutline;
import dev.dragonfly.create.Frames;
import dev.dragonfly.create.Gaze;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;

/** Изогнутый путь — тоже не один блок. */
@Mixin(value = TrackBlockOutline.class, remap = false)
abstract class TrackBlockOutlineMixin {
	@WrapMethod(method = "pickCurves")
	private static void dragonfly$aboard(Minecraft mc, Operation<Void> original) {
		Gaze.around(mc, () -> {
			original.call(mc);
			return TrackBlockOutline.result != null;
		});
	}

	@WrapMethod(method = "drawCurveSelection")
	private static void dragonfly$curve(Minecraft mc, PoseStack poses, MultiBufferSource buffer, Vec3 camera, Operation<Void> original) {
		if (TrackBlockOutline.result != null) {
			Frames.draw(mc, poses, camera, TrackBlockOutline.result.vec(), eye -> original.call(mc, poses, buffer, eye));
		}
	}
}
