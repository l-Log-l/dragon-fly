package dev.dragonfly.mixin;

import dev.dragonfly.construct.Sight;
import dev.dragonfly.yard.Yard;
import java.util.function.BiFunction;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipBlockStateContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockGetter.class)
interface BlockGetterMixin {
	/** Любой луч игры и модов — прицел, взгляд моба, полёт стрелы, взрыв — видит и блоки конструкций. */
	@Inject(method = "clip", at = @At("HEAD"), cancellable = true)
	private void dragonfly$constructs(ClipContext ray, CallbackInfoReturnable<BlockHitResult> result) {
		if (this instanceof Level level && !(ray instanceof Sight.Plain)) {
			BlockHitResult hit = Sight.clip(level, ray);
			if (hit != null) {
				result.setReturnValue(hit);
			}
		}
	}

	/** Нет ли на прямой такого блока: шерсть глушит звук, на чьём бы борту она ни лежала. */
	@Inject(method = "isBlockInLine", at = @At("HEAD"), cancellable = true)
	private void dragonfly$among(ClipBlockStateContext line, CallbackInfoReturnable<BlockHitResult> result) {
		if (this instanceof Level level && !(line instanceof Sight.Line)) {
			BlockHitResult hit = Sight.among(level, line);
			if (hit != null) {
				result.setReturnValue(hit);
			}
		}
	}

	/**
	 * Между двором и миром тридцать миллионов блоков, и луч, который туда пустил чужой мод мимо {@code clip}, шёл бы по ним, пока не
	 * повиснет сервер. Смотреть там не на что.
	 */
	@Inject(method = "traverseBlocks", at = @At("HEAD"), cancellable = true)
	private static <T, C> void dragonfly$nowhere(Vec3 from, Vec3 to, C context, BiFunction<C, BlockPos, T> visit, Function<C, T> miss, CallbackInfoReturnable<T> result) {
		if (Yard.apart(from.x, from.z, to.x, to.z)) {
			result.setReturnValue(miss.apply(context));
		}
	}
}
