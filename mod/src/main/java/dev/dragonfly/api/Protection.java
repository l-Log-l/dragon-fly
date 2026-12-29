package dev.dragonfly.api;

import dev.dragonfly.construct.ServerConstructs;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.ApiStatus;

/** Какие блоки секции 16³ удары не ломают. Заполняют те, кого спросило {@link ConstructEvents#PROTECT}; ответы складываются. */
@ApiStatus.NonExtendable
public interface Protection {
	/** Границы сменились: всех спросят снова. О блоке, который поставили или сломали, говорить не нужно: о его секции спросят и так. */
	static void changed(ServerLevel level) {
		ServerConstructs.of(level).protectionChanged();
	}

	/** Защищена вся секция. */
	void all();

	/** Защищён этот блок. Блок другой секции ничего не меняет. */
	void block(BlockPos pos);

	/** Защищены все блоки секции, о которых сказано «да». */
	void where(Predicate<BlockPos> test);
}
