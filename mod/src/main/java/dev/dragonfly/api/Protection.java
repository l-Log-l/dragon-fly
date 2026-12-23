package dev.dragonfly.api;

import dev.dragonfly.engine.protocol.Mask;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import org.jspecify.annotations.Nullable;

/** Какие блоки секции 16³ удары не ломают. Заполняют те, кого спросило {@link ConstructEvents#PROTECT}; ответы складываются. */
public final class Protection {
	private final SectionPos section;
	private boolean all;
	private short @Nullable [] rows;

	public Protection(SectionPos section) {
		this.section = section;
	}

	/** Защищена вся секция. */
	public void all() {
		all = true;
	}

	/** Защищён этот блок. Блок другой секции ничего не меняет. */
	public void block(BlockPos pos) {
		if (!all && SectionPos.asLong(pos) == section.asLong()) {
			if (rows == null) {
				rows = new short[256];
			}
			rows[(pos.getY() & 15) << 4 | pos.getZ() & 15] |= (short) (1 << (pos.getX() & 15));
		}
	}

	/** Защищены все блоки секции, о которых сказано «да». */
	public void where(Predicate<BlockPos> test) {
		if (!all) {
			section.blocksInside().filter(test).forEach(this::block);
		}
	}

	/** Ответ для движка. */
	public Mask mask() {
		return all ? Mask.ALL : rows == null ? Mask.NONE : new Mask(false, rows);
	}
}
