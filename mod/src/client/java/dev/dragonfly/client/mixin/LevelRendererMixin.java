package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.client.Preview;
import dev.dragonfly.client.iris.ShaderPack;
import dev.dragonfly.client.light.Glow;
import dev.dragonfly.client.light.Shine;
import dev.dragonfly.client.render.ConstructRenderer;
import dev.dragonfly.client.render.Overlay;
import dev.dragonfly.client.render.Terrain;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.SortedSet;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.BlockOutlineRenderState;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.client.renderer.state.LevelRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.BlockDestructionProgress;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
	@Shadow
	@Nullable
	private ClientLevel level;
	@Shadow
	@Final
	private ObjectArrayList<SectionRenderDispatcher.RenderSection> visibleSections;
	@Shadow
	@Final
	private BlockEntityRenderDispatcher blockEntityRenderDispatcher;
	@Shadow
	@Final
	private Long2ObjectMap<SortedSet<BlockDestructionProgress>> destructionProgress;
	@Shadow
	@Nullable
	private ViewArea viewArea;

	// данные

	@Inject(method = "setSectionDirty(IIIZ)V", at = @At("HEAD"), cancellable = true)
	private void dragonfly$dirtyYard(int x, int y, int z, boolean byPlayer, CallbackInfo call) {
		if (Yard.containsChunk(x)) {
			if (level != null) {
				ConstructRenderer.get().dirty(level, x, y, z, byPlayer);
			}
			call.cancel();
		} else {
			Shine.changed(x, y, z);
		}
	}

	@ModifyReturnValue(method = "getLightColor(Lnet/minecraft/world/level/BlockAndTintGetter;Lnet/minecraft/core/BlockPos;)I", at = @At("RETURN"))
	private static int dragonfly$light(int light, BlockAndTintGetter world, BlockPos pos) {
		return world instanceof ClientLevel level ? Glow.block(level, pos, light) : light;
	}

	/** Обход видимых секций начинается от игрока и до двора не доходит. */
	@Inject(method = "onChunkReadyToRender", at = @At("HEAD"), cancellable = true)
	private void dragonfly$yardIsNotAround(ChunkPos pos, CallbackInfo call) {
		if (Yard.containsChunk(pos.x)) {
			call.cancel();
		}
	}

	@Inject(method = "allChanged", at = @At("RETURN"))
	private void dragonfly$allChanged(CallbackInfo call) {
		if (level != null) {
			ConstructRenderer.get().reset(level);
		}
	}

	@Inject(method = "setLevel", at = @At("HEAD"))
	private void dragonfly$leave(@Nullable ClientLevel next, CallbackInfo call) {
		if (level != null && level != next) {
			ClientConstructs.of(level).close();
		}
	}

	// кадр

	@Inject(method = "cullTerrain", at = @At("HEAD"))
	private void dragonfly$start(Camera camera, Frustum frustum, boolean spectator, CallbackInfo call) {
		if (!ShaderPack.shadows()) {
			ConstructRenderer.get().start(level, camera, Terrain.of(viewArea));
		}
	}

	@Inject(method = "cullTerrain", at = @At("RETURN"))
	private void dragonfly$look(Camera camera, Frustum frustum, boolean spectator, CallbackInfo call) {
		if (ShaderPack.shadows()) {
			ConstructRenderer.get().shade(level, camera, frustum);
			return;
		}
		ConstructRenderer.get().look(level, camera, frustum);
		Preview.get().frame();
	}

	@Inject(method = "compileSections", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher;uploadAllPendingUploads()V", shift = At.Shift.AFTER))
	private void dragonfly$settle(Camera camera, CallbackInfo call) {
		ConstructRenderer.get().settle();
	}

	/** Картинка готова и у шейдер-пака, если он есть: теперь поверх неё можно класть своё. */
	@Inject(method = "renderLevel", at = @At("RETURN"))
	private void dragonfly$over(CallbackInfo call, @Local(argsOnly = true, ordinal = 0) Matrix4f view, @Local(argsOnly = true) GpuBufferSlice fog) {
		Overlay.finish(view, fog);
	}

	@Inject(method = "compileSections", at = @At("RETURN"))
	private void dragonfly$build(Camera camera, CallbackInfo call) {
		ConstructRenderer.get().build();
	}

	@Inject(method = "prepareChunkRenders", at = @At("RETURN"), cancellable = true)
	private void dragonfly$draw(Matrix4fc view, double camX, double camY, double camZ, CallbackInfoReturnable<ChunkSectionsToRender> result) {
		result.setReturnValue(ConstructRenderer.get().draw(level, result.getReturnValue(), view, new Vec3(camX, camY, camZ), visibleSections));
	}

	/** Оборачивает целиком: Sodium собирает свои сам, а до тела метода уже не доходит. */
	@WrapMethod(method = "extractVisibleBlockEntities")
	private void dragonfly$extractBlockEntities(Camera camera, float part, LevelRenderState state, Operation<Void> original) {
		original.call(camera, part, state);
		ConstructRenderer.get().extractBlockEntities(level, blockEntityRenderDispatcher, part, destructionProgress);
	}

	@Inject(method = "submitBlockEntities", at = @At("RETURN"))
	private void dragonfly$submitBlockEntities(PoseStack poses, LevelRenderState state, SubmitNodeStorage nodes, CallbackInfo call) {
		ConstructRenderer.get().submitBlockEntities(blockEntityRenderDispatcher, poses, nodes, state.cameraRenderState, one -> true);
		ConstructRenderer.get().sketch(level, poses, nodes, state.cameraRenderState, false);
	}

	@Unique
	private @Nullable ClientConstruct dragonfly$construct(BlockPos pos) {
		return level != null && Yard.contains(pos) ? ClientConstructs.of(level).at(pos.getX(), pos.getZ()) : null;
	}

	// рамки, картины и другие жители двора

	@WrapOperation(method = "extractVisibleEntities", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;shouldRender(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDD)Z"))
	private boolean dragonfly$isNear(EntityRenderDispatcher dispatcher, Entity entity, Frustum frustum, double x, double y, double z, Operation<Boolean> original) {
		return ConstructRenderer.near(level, entity, x, y, z, (eyeX, eyeY, eyeZ) -> original.call(dispatcher, entity, frustum, eyeX, eyeY, eyeZ));
	}

	/** Секции двора собирает не игра, и ждать их ей не надо. */
	@Inject(method = "isSectionCompiledAndVisible", at = @At("HEAD"), cancellable = true)
	private void dragonfly$yardIsBuilt(BlockPos pos, CallbackInfoReturnable<Boolean> result) {
		if (Yard.contains(pos)) {
			result.setReturnValue(true);
		}
	}

	@WrapOperation(method = "submitEntities", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;submit(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lnet/minecraft/client/renderer/state/CameraRenderState;DDDLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;)V"))
	private void dragonfly$submit(EntityRenderDispatcher dispatcher, EntityRenderState state, CameraRenderState camera, double x, double y, double z, PoseStack poses, SubmitNodeCollector nodes, Operation<Void> original) {
		ConstructRenderer.submitEntity(level, state, poses, camera,
				(eye, atX, atY, atZ) -> original.call(dispatcher, state, eye, atX, atY, atZ, poses, nodes));
	}

	// контур и трещины

	@ModifyArg(method = "extractBlockOutline", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/border/WorldBorder;isWithinBounds(Lnet/minecraft/core/BlockPos;)Z"))
	private BlockPos dragonfly$beyondBorder(BlockPos pos) {
		return Constructs.place(level, pos);
	}

	/** Контур блока рисуется в осях конструкции, от её нуля. */
	@WrapMethod(method = "renderHitOutline")
	private void dragonfly$outline(PoseStack poses, VertexConsumer lines, double camX, double camY, double camZ, BlockOutlineRenderState state, int color, float width, Operation<Void> original) {
		ClientConstruct construct = dragonfly$construct(state.pos());
		if (construct == null) {
			original.call(poses, lines, camX, camY, camZ, state, color, width);
			return;
		}
		BlockPos zero = construct.zero;
		poses.pushPose();
		ConstructRenderer.enter(poses, construct.frame(), new Vec3(camX, camY, camZ));
		original.call(poses, lines, (double) zero.getX(), (double) zero.getY(), (double) zero.getZ(), state, color, width);
		poses.popPose();
	}

	@WrapOperation(method = "extractBlockDestroyAnimation", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;distToCenterSqr(DDD)D"))
	private double dragonfly$cracksAreNear(BlockPos pos, double x, double y, double z, Operation<Double> original) {
		ClientConstruct construct = dragonfly$construct(pos);
		return construct == null ? original.call(pos, x, y, z) : construct.toWorld(Vec3.atCenterOf(pos)).distanceToSqr(x, y, z);
	}

	@WrapOperation(method = "renderBlockDestroyAnimation", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(DDD)V"))
	private void dragonfly$cracks(PoseStack poses, double x, double y, double z, Operation<Void> original, @Local BlockPos pos, @Local Vec3 camera) {
		ClientConstruct construct = dragonfly$construct(pos);
		if (construct == null) {
			original.call(poses, x, y, z);
		} else {
			ConstructRenderer.enter(poses, construct.frame(), camera);
			original.call(poses, (double) (pos.getX() - construct.zero.getX()), (double) (pos.getY() - construct.zero.getY()), (double) (pos.getZ() - construct.zero.getZ()));
		}
	}
}
