package dev.dragonfly.create.mixin.world;

import com.zurrtum.create.foundation.blockEntity.SmartBlockEntity;
import dev.dragonfly.api.Relocated;
import dev.dragonfly.create.Relocation;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Rotation;
import org.spongepowered.asm.mixin.Mixin;

/** Механизм Create переезжает с блоком: чужие адреса в нём — на новые, а сам он не разбирается. */
@Mixin(value = SmartBlockEntity.class, remap = false)
abstract class SmartBlockEntityMixin implements Relocated {
	@Override
	public void departs() {
		Relocation.departs((SmartBlockEntity) (Object) this);
	}

	@Override
	public void relocated(UnaryOperator<BlockPos> moved, Rotation turn) {
		Relocation.arrives((SmartBlockEntity) (Object) this, moved, turn);
	}
}
