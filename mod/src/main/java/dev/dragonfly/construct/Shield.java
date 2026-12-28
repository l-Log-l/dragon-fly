package dev.dragonfly.construct;

import dev.dragonfly.api.Protection;
import dev.dragonfly.engine.protocol.Mask;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import org.jspecify.annotations.Nullable;

/** Что ответили о защите одной секции. */
final class Shield implements Protection {
	private final SectionPos section;
	private boolean all;
	private short @Nullable [] rows;

	Shield(SectionPos section) {
		this.section = section;
	}

	@Override
	public void all() {
		all = true;
	}

	@Override
	public void block(BlockPos pos) {
		if (!all && SectionPos.asLong(pos) == section.asLong()) {
			if (rows == null) {
				rows = new short[256];
			}
			rows[(pos.getY() & 15) << 4 | pos.getZ() & 15] |= (short) (1 << (pos.getX() & 15));
		}
	}

	@Override
	public void where(Predicate<BlockPos> test) {
		if (!all) {
			section.blocksInside().filter(test).forEach(this::block);
		}
	}

	/** Ответ для движка. */
	Mask mask() {
		return all ? Mask.ALL : rows == null ? Mask.NONE : new Mask(false, rows);
	}
}
