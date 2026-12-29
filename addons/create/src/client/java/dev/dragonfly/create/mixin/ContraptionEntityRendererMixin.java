package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.zurrtum.create.client.content.contraptions.render.ContraptionEntityRenderer;
import com.zurrtum.create.content.contraptions.AbstractContraptionEntity;
import dev.dragonfly.api.Construct;
import dev.dragonfly.create.Overboard;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Без Flywheel и под шейдерами постройку рисует сама игра, и на место её ставит основа. Здесь — камера, от которой постройка считает, что ей видно, и свет: его она
 * спрашивает там, где стоит, во {@code float}, а во дворе он различает только каждый второй блок. Поэтому спросит она о том месте мира, где её видно.
 */
@Mixin(value = ContraptionEntityRenderer.class, remap = false)
abstract class ContraptionEntityRendererMixin {
	@ModifyExpressionValue(method = "extractRenderState", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;position()Lnet/minecraft/world/phys/Vec3;", remap = true))
	private Vec3 dragonfly$eye(Vec3 camera, @Local(argsOnly = true) AbstractContraptionEntity entity) {
		return Overboard.place(entity.level(), camera, entity.blockPosition());
	}

	@WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE", target = "Lorg/joml/Matrix4f;setTranslation(FFF)Lorg/joml/Matrix4f;"))
	private Matrix4f dragonfly$lit(Matrix4f matrix, float x, float y, float z, Operation<Matrix4f> original, @Local(argsOnly = true) AbstractContraptionEntity entity,
			@Local(argsOnly = true) ContraptionEntityRenderer.AbstractContraptionState state) {
		BlockPos near = entity.blockPosition();
		Construct ship = Construct.at(entity.level(), near);
		return ship == null ? original.call(matrix, x, y, z)
				: matrix.set(ship.matrix(near, Vec3.ZERO)).translate((float) (state.x - near.getX()), (float) (state.y - near.getY()), (float) (state.z - near.getZ()));
	}
}
