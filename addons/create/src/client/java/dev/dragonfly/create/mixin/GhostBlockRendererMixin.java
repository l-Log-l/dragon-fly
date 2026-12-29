package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.zurrtum.create.client.catnip.ghostblock.GhostBlockParams;
import com.zurrtum.create.client.catnip.render.SuperRenderTypeBuffer;
import dev.dragonfly.create.Frames;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;

/** Призрак блока, который вот-вот поставят на корабль. */
@Mixin(targets = {"com.zurrtum.create.client.catnip.ghostblock.GhostBlockRenderer$DefaultGhostBlockRenderer",
		"com.zurrtum.create.client.catnip.ghostblock.GhostBlockRenderer$TransparentGhostBlockRenderer"}, remap = false)
abstract class GhostBlockRendererMixin {
	@WrapMethod(method = "render")
	private void dragonfly$aboard(Minecraft mc, PoseStack poses, SuperRenderTypeBuffer buffer, Vec3 camera, GhostBlockParams params, Operation<Void> original) {
		Frames.draw(mc, poses, camera, Vec3.atCenterOf(((GhostBlockParamsAccessor) params).dragonfly$pos()), eye -> original.call(mc, poses, buffer, eye, params));
	}
}
