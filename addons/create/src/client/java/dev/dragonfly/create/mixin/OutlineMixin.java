package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.zurrtum.create.client.catnip.outliner.AABBOutline;
import com.zurrtum.create.client.catnip.outliner.BlockClusterOutline;
import com.zurrtum.create.client.catnip.outliner.ChasingAABBOutline;
import com.zurrtum.create.client.catnip.outliner.ItemOutline;
import com.zurrtum.create.client.catnip.outliner.LineOutline;
import com.zurrtum.create.client.catnip.render.SuperRenderTypeBuffer;
import com.zurrtum.create.client.foundation.blockEntity.behaviour.ValueBox;
import dev.dragonfly.create.Frames;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;

/** Рамка у блока корабля рисуется в осях корабля. */
@Mixin(value = {AABBOutline.class, BlockClusterOutline.class, ChasingAABBOutline.class, ItemOutline.class, LineOutline.class, ValueBox.class}, remap = false)
abstract class OutlineMixin {
	@WrapMethod(method = "render")
	private void dragonfly$aboard(Minecraft mc, PoseStack poses, SuperRenderTypeBuffer buffer, Vec3 camera, float part, Operation<Void> original) {
		Frames.draw(mc, poses, camera, ((Frames.Placed) this).dragonfly$place(), eye -> original.call(mc, poses, buffer, eye, part));
	}
}
