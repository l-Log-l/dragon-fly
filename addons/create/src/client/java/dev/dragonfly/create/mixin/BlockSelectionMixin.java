package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.zurrtum.create.client.content.equipment.clipboard.ClipboardValueSettingsClientHandler;
import com.zurrtum.create.client.content.trains.track.TrackBlockOutline;
import dev.dragonfly.create.Frames;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;

/** Свой контур блока под прицелом — вместо контура игры. */
@Mixin(value = {ClipboardValueSettingsClientHandler.class, TrackBlockOutline.class}, remap = false)
abstract class BlockSelectionMixin {
	@WrapMethod(method = "drawCustomBlockSelection")
	private static boolean dragonfly$aboard(Minecraft mc, BlockPos pos, MultiBufferSource buffer, Vec3 camera, PoseStack poses, Operation<Boolean> original) {
		boolean[] drawn = new boolean[1];
		Frames.draw(mc, poses, camera, Vec3.atCenterOf(pos), eye -> drawn[0] = original.call(mc, pos, buffer, eye, poses));
		return drawn[0];
	}
}
