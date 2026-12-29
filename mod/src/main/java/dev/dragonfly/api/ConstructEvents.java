package dev.dragonfly.api;

import dev.dragonfly.Faults;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.Nullable;

/**
 * Что происходит с конструкциями. Всё зовётся в потоке сервера, и делать в ответ можно что угодно. Ошибка в обработчике попадёт в журнал с
 * именем мода, а сервер продолжит работать.
 */
public final class ConstructEvents {
	/** Конструкция появилась, и все её блоки уже на месте. */
	public static final Event<Appeared> APPEARED = EventFactory.createArrayBacked(Appeared.class,
			listeners -> (construct, origin) -> Faults.each(listeners, one -> one.appeared(construct, origin)));

	/** Конструкции больше нет. О себе она ещё расскажет, и данные на ней прочесть можно, но блоков у неё уже не осталось. При остановке сервера не зовётся. */
	public static final Event<Gone> GONE = EventFactory.createArrayBacked(Gone.class,
			listeners -> (construct, reason) -> Faults.each(listeners, one -> one.gone(construct, reason)));

	/**
	 * От конструкции отвалился кусок и стал отдельной. Его места во дворе — новые, а где он в мире, там и был. Сразу после этого о нём
	 * расскажет {@link #APPEARED}.
	 */
	public static final Event<Parted> PARTED = EventFactory.createArrayBacked(Parted.class,
			listeners -> (whole, piece) -> Faults.each(listeners, one -> one.parted(whole, piece)));

	/** Начало тика каждой конструкции, которая {@linkplain Construct#ticking живёт}: она уже на новом месте, а мир вокруг ещё не тикал. */
	public static final Event<Tick> TICK = EventFactory.createArrayBacked(Tick.class,
			listeners -> construct -> Faults.each(listeners, one -> one.tick(construct)));

	/**
	 * Конструкция ударилась. Об одной и той же паре за тик говорится один раз: о самом сильном её ударе. Касание медленнее одного блока в секунду —
	 * не удар. В груде ящиков ударов бывают сотни за тик, поэтому лишние отсеивайте сразу, по {@link Hit#energy()}.
	 */
	public static final Event<Knocked> HIT = EventFactory.createArrayBacked(Knocked.class,
			listeners -> listeners.length == 0 ? Faults.HUSH : hit -> Faults.each(listeners, one -> one.hit(hit)));

	/**
	 * Удар ломает блок. Он ещё стоит, со всем, что в нём, и сейчас рассыплется на вещи. Поставите вместо него другой — останется тот. Уцелеть же
	 * он не может: об этом спрашивают заранее, см. {@link #PROTECT}.
	 */
	public static final Event<Smashed> SMASH = EventFactory.createArrayBacked(Smashed.class,
			listeners -> smash -> Faults.each(listeners, one -> one.smash(smash)));

	/**
	 * Какие блоки удары не ломают: земля под защитой, чужой дом, свой неразрушимый блок. Спрашивают заранее, потому что в миг удара движку ждать
	 * некогда: о секции — когда рядом с ней появляется конструкция, и снова — когда в ней сменился блок. Врезавшийся в защищённую стену ломается
	 * о неё сам. Сменились границы, а не блоки — позовите {@link Protection#changed}, и всех спросят заново.
	 */
	public static final Event<Protect> PROTECT = EventFactory.createArrayBacked(Protect.class, listeners -> (level, section, protection) -> {
		// кто не смог ответить, тот, наверное, запретил бы: пусть лучше уцелеет лишнее
		if (!Faults.each(listeners, one -> one.protect(level, section, protection))) {
			protection.all();
		}
	});

	/** Блоки вот-вот станут конструкцией. Можно запретить и сказать почему. */
	public static final Event<Assemble> ASSEMBLE = EventFactory.createArrayBacked(Assemble.class, listeners -> request -> {
		if (!Faults.each(listeners, one -> one.assemble(request))) {
			request.refuse(Component.translatable("construct.dragonfly.refusal.not_allowed"));
		}
	});

	/**
	 * Игрок хочет взять конструкцию грави-пушкой, толкнуть, закрепить или посадить. Кто ответил {@code false}, тот запретил: чужое, приват.
	 * Спрашивают в миг щелчка; что игрок уже несёт, то он несёт.
	 */
	public static final Event<Grab> GRAB = EventFactory.createArrayBacked(Grab.class, listeners -> (player, construct) ->
			Faults.all(listeners, one -> one.grab(player, construct)));

	/**
	 * Сейчас она перестанет быть собой: дошла до своего места и станет блоками мира, рассыплется или её уберут. Пора сложить в блоки то, что живёт на ней не
	 * блоками, — лопасти на подшипнике, вытянутый поршень: сложенное сядет, рассыплется и высыплет свои вещи вместе с остальным. Садится ли она, скажет
	 * {@link Construct#landing()}: место для сложенного проверят тиком позже, и если занято, она пойдёт к другому. Села — будет {@link #GONE}, и тогда всё
	 * можно завести снова; передумала — {@code landing()} ответит «нет».
	 */
	public static final Event<Fold> FOLD = EventFactory.createArrayBacked(Fold.class,
			listeners -> construct -> Faults.each(listeners, one -> one.fold(construct)));

	/**
	 * Чем ещё, кроме клея самой основы, склеены блоки: стапель возьмёт всё, что склеено с ним. Спрашивают и на сервере, и у игрока — для предпросмотра.
	 */
	public static final Event<Glued> GLUED = EventFactory.createArrayBacked(Glued.class,
			listeners -> (level, near, glued) -> Faults.each(listeners, one -> one.glued(level, near, glued)));

	/**
	 * Блоки переехали: в конструкцию, из неё или в отвалившийся кусок. Для тех, кто помнит их по координатам, а сам стоит на месте, ср.
	 * {@link Relocated}. Здесь только поправьте адреса: переезд ещё идёт. Всё остальное — в {@link #APPEARED} и {@link #GONE}.
	 */
	public static final Event<Moved> RELOCATED = EventFactory.createArrayBacked(Moved.class,
			listeners -> (level, moved) -> Faults.each(listeners, one -> one.moved(level, moved)));

	private ConstructEvents() {
	}

	/** Откуда она взялась. */
	public enum Origin {
		/** Собрана из блоков мира. */
		ASSEMBLED,
		/** Отвалилась или отделена от другой. */
		PARTED,
		/** Построена {@linkplain Construct#build по чертежу}. */
		BUILT,
		/** Поднята с диска: рядом появился игрок. */
		LOADED
	}

	/** Куда она делась. */
	public enum Reason {
		/** Её блоки снова стали блоками мира. */
		LANDED,
		/** Её {@linkplain Construct#place поставили} на другую: теперь она — часть той. */
		JOINED,
		/** Не осталось ни одного блока. */
		BROKEN,
		/** Упала в пустоту под миром. */
		LOST,
		/** Легла на диск: рядом никого. Вернётся с тем же номером. */
		STORED,
		/** Её {@linkplain Construct#remove убрали}. */
		REMOVED
	}

	@FunctionalInterface
	public interface Appeared {
		void appeared(Construct construct, Origin origin);
	}

	@FunctionalInterface
	public interface Gone {
		void gone(Construct construct, Reason reason);
	}

	@FunctionalInterface
	public interface Parted {
		void parted(Construct whole, Construct piece);
	}

	@FunctionalInterface
	public interface Tick {
		void tick(Construct construct);
	}

	@FunctionalInterface
	public interface Knocked {
		void hit(Hit hit);
	}

	/** Удар. */
	@ApiStatus.NonExtendable
	public interface Hit {
		ServerLevel level();

		/** Кто столкнулся: одна конструкция, если с миром, или две. */
		List<Construct> constructs();

		/** Какие блоки встретились: того, кто первый в {@link #constructs()}, а за ним второго или мира. У края мира блока нет. */
		List<BlockPos> blocks();

		/** Где в мире. */
		Vec3 point();

		/** С какой скоростью сошлись, блоков в секунду. */
		double speed();

		/** Сколько при этом ушло движения, Дж. Блок камня, упавший с пяти блоков, — около 130 000. */
		double energy();

		/** Импульс, Н·с. */
		double impulse();
	}

	@FunctionalInterface
	public interface Smashed {
		void smash(Smash smash);
	}

	/** Блок, который ломает удар. */
	@ApiStatus.NonExtendable
	public interface Smash {
		ServerLevel level();

		/** Где он; у конструкции — во дворе. */
		BlockPos pos();

		BlockState state();

		/** Чей он; {@code null} — мира. */
		@Nullable Construct construct();

		/** Обо что он разбился; {@code null} — о мир или о его границу. */
		@Nullable Construct by();

		/** Скорость сближения, блоков в секунду. */
		double speed();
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
	public interface Assemble {
		void assemble(Request request);
	}

	/** Просьба собрать конструкцию или отделить от неё часть. */
	@ApiStatus.NonExtendable
	public interface Request {
		ServerLevel level();

		/** Кто просит; {@code null} — редстоун, команда или другой мод. */
		@Nullable ServerPlayer player();

		/** От какой конструкции отделяют; {@code null} — собирают из блоков мира. */
		@Nullable Construct from();

		/** Перебирает блоки: места в мире или во дворе. */
		void forEachBlock(Consumer<BlockPos> each);

		/**
		 * Записывает это на то, что соберут: с этим оно и появится. Так заводят хозяина — того, кто собрал.
		 *
		 * @see Construct#set
		 */
		<T> void set(ConstructData<T> data, T value);

		/** Нельзя, и вот почему: это увидит игрок. */
		void refuse(Component why);
	}

	@FunctionalInterface
	public interface Grab {
		boolean grab(ServerPlayer player, Construct construct);
	}

	@FunctionalInterface
	public interface Fold {
		void fold(Construct construct);
	}

	@FunctionalInterface
	public interface Glued {
		/**
		 * @param near  коробка мира или двора
		 * @param glued сюда назвать области клея, которые с ней пересекаются: внутри одной всё держится вместе
		 */
		void glued(Level level, AABB near, Consumer<AABB> glued);
	}

	@FunctionalInterface
	public interface Moved {
		/** @param moved новый адрес по прежнему; кто никуда не ехал, у того он тот же */
		void moved(ServerLevel level, UnaryOperator<BlockPos> moved);
	}
}
