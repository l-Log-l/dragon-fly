package dev.dragonfly.create.mixin.world;

import com.zurrtum.create.content.contraptions.glue.SuperGlueEntity;
import dev.dragonfly.api.Relocated;
import dev.dragonfly.create.GlueAreas;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Rotation;
import org.spongepowered.asm.mixin.Mixin;

/** Клей едет за блоками, которые склеил. */
@Mixin(value = SuperGlueEntity.class, remap = false)
abstract class SuperGlueEntityMixin implements Relocated {
	@Override
	public void relocated(UnaryOperator<BlockPos> moved, Rotation turn) {
		GlueAreas.relocated((SuperGlueEntity) (Object) this, moved);
	}
}
