package dev.dragonfly.api;

import dev.dragonfly.construct.ServerConstruct;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/** Что происходит с конструкциями. Всё зовётся в потоке сервера. */
public final class ConstructEvents {
	/**
	 * Какие блоки удары не ломают: земля под защитой, чужой дом. Спрашивают заранее, о каждой секции один раз — когда рядом с ней
	 * появляется конструкция, — потому что в миг удара движку ждать некогда. Врезавшийся в защищённую стену ломается о неё сам.
	 * Границы сменились — позовите {@link dev.dragonfly.construct.ServerConstructs#protectionChanged}, и всех спросят снова.
	 */
	public static final Event<Protect> PROTECT = EventFactory.createArrayBacked(Protect.class, listeners -> (level, section, protection) -> {
		for (Protect listener : listeners) {
			listener.protect(level, section, protection);
		}
	});

	/** Удар ломает блок. Блок ещё стоит, со всем, что в нём, и сейчас рассыплется на вещи. Запретить это уже нельзя: см. {@link #PROTECT}. */
	public static final Event<Smash> SMASH = EventFactory.createArrayBacked(Smash.class, listeners -> (level, pos, state, of, by, speed) -> {
		for (Smash listener : listeners) {
			listener.smash(level, pos, state, of, by, speed);
		}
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

	/**
	 * Игрок хочет взять конструкцию грави-пушкой, толкнуть её или закрепить. Кто ответил {@code false}, тот запретил: чужое, приват.
	 * Спрашивают в миг щелчка; что игрок уже несёт, то он несёт.
	 */
	public static final Event<Grab> GRAB = EventFactory.createArrayBacked(Grab.class, listeners -> (player, construct) -> {
		for (Grab listener : listeners) {
			if (!listener.grab(player, construct)) {
				return false;
			}
		}
		return true;
	});

	private ConstructEvents() {
	}

	@FunctionalInterface
	public interface Protect {
		/**
		 * @param section    секция мира, а у конструкции — её место во дворе
		 * @param protection сюда ответить
		 */
		void protect(ServerLevel level, SectionPos section, Protection protection);
	}

	@FunctionalInterface
	public interface Smash {
		/**
		 * @param pos   место блока; у конструкции — во дворе
		 * @param of    чей это блок; {@code null} — мира
		 * @param by    обо что он разбился; {@code null} — о мир или о его границу
		 * @param speed скорость сближения, блоков в секунду
		 */
		void smash(ServerLevel level, BlockPos pos, BlockState state, @Nullable ServerConstruct of, @Nullable ServerConstruct by, float speed);
	}

	@FunctionalInterface
	public interface Parted {
		void parted(ServerConstruct whole, ServerConstruct piece);
	}

	@FunctionalInterface
	public interface Grab {
		boolean grab(ServerPlayer player, ServerConstruct construct);
	}
}
