package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.zurrtum.create.client.flywheel.api.visualization.VisualizationContext;
import com.zurrtum.create.client.flywheel.lib.visual.AbstractBlockEntityVisual;
import com.zurrtum.create.client.flywheel.lib.visual.AbstractVisual;
import dev.dragonfly.create.Deck;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Position;
import net.minecraft.world.level.Level;
import org.joml.FrustumIntersection;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Видно ли механизм и часто ли его обновлять, решает его место в мире, а не на корабле. */
@Mixin(value = AbstractBlockEntityVisual.class, remap = false)
abstract class AbstractBlockEntityVisualMixin extends AbstractVisual {
	private AbstractBlockEntityVisualMixin(VisualizationContext context, Level level, float part) {
		super(context, level, part);
	}

	@WrapOperation(method = "isVisible", at = @At(value = "INVOKE", target = "Lorg/joml/FrustumIntersection;testSphere(FFFF)Z"))
	private boolean dragonfly$aboard(FrustumIntersection frustum, float x, float y, float z, float radius, Operation<Boolean> original) {
		if (visualizationContext instanceof Deck deck) {
			Vector3f world = deck.world(x, y, z);
			return original.call(frustum, world.x, world.y, world.z, radius);
		}
		return original.call(frustum, x, y, z, radius);
	}

	/** Далёкие обновляются не каждый кадр, а до двора — тридцать миллионов блоков: крышка сундука открывалась бы рывками. */
	@WrapOperation(method = "doDistanceLimitThisFrame", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;distToCenterSqr(Lnet/minecraft/core/Position;)D", remap = true))
	private double dragonfly$near(BlockPos pos, Position eye, Operation<Double> original) {
		return visualizationContext instanceof Deck deck ? deck.apart(pos, eye) : original.call(pos, eye);
	}
}
