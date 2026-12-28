package dev.dragonfly.client.iris.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.dragonfly.client.render.ConstructRenderer;
import net.irisshaders.iris.mixin.LevelRendererAccessor;
import net.irisshaders.iris.shadows.ShadowRenderer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.client.renderer.state.LevelRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Тени шейдер-пака: то, что стоит на корабле, бросает их вместе с ним. Сами блоки конструкций уже нарисованы вместе с миром. */
@Mixin(value = ShadowRenderer.class, remap = false)
abstract class ShadowRendererMixin {
	@Shadow
	@Final
	private boolean shouldRenderEntities;
	@Shadow
	@Final
	private boolean shouldRenderBlockEntities;
	@Shadow
	@Final
	private boolean shouldRenderLightBlockEntities;

	/** Паку могут быть нужны все сундуки и таблички или только те, что светятся. */
	@Inject(method = "renderBlockEntities", at = @At("RETURN"))
	private void dragonfly$blockEntities(LevelRendererAccessor renderer, PoseStack poses, SubmitNodeStorage nodes, LevelRenderState state, Camera camera, CallbackInfoReturnable<Integer> result) {
		if (shouldRenderBlockEntities || shouldRenderLightBlockEntities) {
			ConstructRenderer.get().submitBlockEntities(Minecraft.getInstance().getBlockEntityRenderDispatcher(), poses, nodes, state.cameraRenderState,
					one -> shouldRenderBlockEntities || one.blockState.getLightEmission() > 0);
		}
		if (shouldRenderEntities || shouldRenderBlockEntities) {
			ConstructRenderer.get().sketch(Minecraft.getInstance().level, poses, nodes, state.cameraRenderState, true);
		}
	}

	@WrapOperation(method = "extractVisibleEntities", at = @At(value = "INVOKE", remap = true,
			target = "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;shouldRender(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDD)Z"))
	private boolean dragonfly$isNear(EntityRenderDispatcher dispatcher, Entity entity, Frustum frustum, double x, double y, double z, Operation<Boolean> original) {
		return ConstructRenderer.near(Minecraft.getInstance().level, entity, x, y, z, (eyeX, eyeY, eyeZ) -> original.call(dispatcher, entity, frustum, eyeX, eyeY, eyeZ));
	}

	@WrapOperation(method = "renderEntities", at = @At(value = "INVOKE", remap = true,
			target = "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;submit(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lnet/minecraft/client/renderer/state/CameraRenderState;DDDLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;)V"))
	private void dragonfly$submit(EntityRenderDispatcher dispatcher, EntityRenderState state, CameraRenderState camera, double x, double y, double z, PoseStack poses, SubmitNodeCollector nodes, Operation<Void> original) {
		ConstructRenderer.submitEntity(Minecraft.getInstance().level, state, poses, camera, (eye, atX, atY, atZ) -> original.call(dispatcher, state, eye, atX, atY, atZ, poses, nodes));
	}
}
