package dev.dragonfly.mixin;

import dev.dragonfly.yard.Yard;
import java.util.List;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockPos.class)
abstract class BlockPosMixin {
	/**
	 * Мод мог взять один угол от места моба, а другой — от клетки палубы под ним. Между ними тридцать миллионов блоков, и сервер встал бы,
	 * перебирая их. В такой коробке нет ничего; вывернутой наизнанку это тоже касается.
	 */
	@Inject(method = "betweenClosed(IIIIII)Ljava/lang/Iterable;", at = @At("HEAD"), cancellable = true)
	private static void dragonfly$nonsense(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, CallbackInfoReturnable<Iterable<BlockPos>> info) {
		if (maxX < minX || maxY < minY || maxZ < minZ || Yard.contains(maxX) && !Yard.contains(minX)) {
			info.setReturnValue(List.of());
		}
	}
}
