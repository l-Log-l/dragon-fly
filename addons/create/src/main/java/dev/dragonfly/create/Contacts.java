package dev.dragonfly.create;

import com.zurrtum.create.api.behaviour.movement.MovementBehaviour;
import com.zurrtum.create.content.contraptions.TranslatingContraption;
import com.zurrtum.create.content.kinetics.base.BlockBreakingMovementBehaviour;
import dev.dragonfly.api.Construct;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/** Постройка корабля и мир вокруг: лебёдка опускает платформу с дирижабля, и та встаёт на землю, а не уходит в неё. */
public final class Contacts {
	private Contacts() {
	}

	/** @param anchor куда она вот-вот встанет */
	public static boolean aground(Level level, TranslatingContraption contraption, BlockPos anchor, @Nullable Direction way) {
		Construct ship = way == null ? null : Construct.at(level, anchor);
		if (ship == null) {
			return false;
		}
		for (BlockPos part : contraption.getOrCreateColliders(level, way)) {
			BlockPos there = BlockPos.containing(ship.toWorld(part.offset(anchor)));
			if (!level.isLoaded(there)) {
				continue;
			}
			BlockState ground = level.getBlockState(there);
			if (ground.getCollisionShape(level, there).isEmpty()) {
				continue;
			}
			boolean digs = MovementBehaviour.REGISTRY.get(contraption.getBlocks().get(part).state()) instanceof BlockBreakingMovementBehaviour drill && drill.canBreak(level, there, ground);
			if (!digs) {
				return true;
			}
		}
		return false;
	}
}
