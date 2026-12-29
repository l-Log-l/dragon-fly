package dev.dragonfly.create.mixin;

import com.zurrtum.create.client.catnip.outliner.BlockClusterOutline;
import dev.dragonfly.create.Frames;
import java.util.Iterator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Где стоит эта куча блоков, помнит её закрытая часть; хватит и первого блока. */
@Mixin(value = BlockClusterOutline.class, remap = false)
abstract class BlockClusterOutlineMixin implements Frames.Placed {
	@Unique
	private Vec3 dragonfly$first = Vec3.ZERO;

	@Inject(method = "<init>", at = @At("TAIL"))
	private void dragonfly$look(Iterable<BlockPos> cells, CallbackInfo info) {
		Iterator<BlockPos> first = cells.iterator();
		if (first.hasNext()) {
			dragonfly$first = Vec3.atCenterOf(first.next());
		}
	}

	@Override
	public Vec3 dragonfly$place() {
		return dragonfly$first;
	}
}
