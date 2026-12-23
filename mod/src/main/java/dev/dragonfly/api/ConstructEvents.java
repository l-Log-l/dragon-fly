package dev.dragonfly.api;

import dev.dragonfly.construct.ServerConstruct;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/** Что происходит с конструкциями. Всё зовётся в потоке сервера. */
public final class ConstructEvents {
	/**
	 * Можно ли удару сломать этот блок. Хватит одного «нет»: блок останется, а то, что в него врезалось, вытолкнет обратно. Для защиты
	 * территорий и для блоков, которые ломаются по-своему.
	 */
	public static final Event<AllowBreak> ALLOW_BREAK = EventFactory.createArrayBacked(AllowBreak.class, listeners -> (level, pos, state, hit) -> {
		for (AllowBreak listener : listeners) {
			if (!listener.allow(level, pos, state, hit)) {
				return false;
			}
		}
		return true;
	});

	/**
	 * От конструкции отвалился кусок и стал отдельной. Клетки те же: блок, который был на столько-то от нуля прежней, теперь на столько же
	 * от нуля куска, и поза у них в этот миг одна.
	 */
	public static final Event<Parted> PARTED = EventFactory.createArrayBacked(Parted.class, listeners -> (whole, piece) -> {
		for (Parted listener : listeners) {
			listener.parted(whole, piece);
		}
	});

	private ConstructEvents() {
	}

	@FunctionalInterface
	public interface AllowBreak {
		/**
		 * @param pos место блока; у конструкции — во дворе
		 * @param hit удар
		 */
		boolean allow(ServerLevel level, BlockPos pos, BlockState state, Hit hit);
	}

	/**
	 * Удар, который ломает блок.
	 *
	 * @param of    чей это блок; {@code null} — мира
	 * @param by    что в него врезалось; {@code null} — мир
	 * @param speed скорость сближения, блоков в секунду
	 */
	public record Hit(@Nullable ServerConstruct of, @Nullable ServerConstruct by, float speed) {
	}

	@FunctionalInterface
	public interface Parted {
		void parted(ServerConstruct whole, ServerConstruct piece);
	}
}
