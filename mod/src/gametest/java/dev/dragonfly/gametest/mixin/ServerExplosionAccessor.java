package dev.dragonfly.gametest.mixin;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ServerExplosion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ServerExplosion.class)
public interface ServerExplosionAccessor {
	/** Что взрыв сломает, — без самого взрыва. */
	@Invoker("calculateExplodedPositions")
	List<BlockPos> dragonfly$rays();
}
