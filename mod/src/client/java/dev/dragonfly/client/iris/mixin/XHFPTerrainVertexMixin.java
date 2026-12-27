package dev.dragonfly.client.iris.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.client.sodium.SodiumLight;
import net.irisshaders.iris.vertices.sodium.terrain.XHFPTerrainVertex;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Вершина мира, какой её записывает Iris, если шейдер-паку нужно больше, чем Sodium. */
@Mixin(value = XHFPTerrainVertex.class, remap = false)
abstract class XHFPTerrainVertexMixin {
	/** Iris выбрасывает всё, что Sodium пишет о материале, а с ним и {@link SodiumLight#mark нашу метку}: её место у него свободно. */
	@ModifyExpressionValue(method = "write", at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/vertices/sodium/terrain/XHFPTerrainVertex;packLightAndData(IZI)I"))
	private int dragonfly$side(int packed, @Local(argsOnly = true, ordinal = 0) int material) {
		return packed | (material & SodiumLight.MARK) << 16;
	}

	/**
	 * Где середина блока, Iris считает по его координатам в мире, дробями. Во дворе они такие, что точности не хватит и на целый блок, а нужны
	 * из них только последние четыре бита: по ним выходит то же самое.
	 */
	@WrapOperation(method = "write", at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/vertices/ExtendedDataHelper;computeMidBlock(FFFIII)I"))
	private int dragonfly$middle(float x, float y, float z, int blockX, int blockY, int blockZ, Operation<Integer> original) {
		return original.call(x, y, z, blockX & 15, blockY & 15, blockZ & 15);
	}
}
