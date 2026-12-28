package dev.dragonfly.api.client;

import dev.dragonfly.Faults;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.ConstructData;
import dev.dragonfly.client.render.Sketch;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;

/**
 * Что происходит с конструкциями у игрока. Всё зовётся в потоке игры. Ошибка в обработчике попадёт в журнал с именем мода, а игра и остальные
 * моды продолжат работать.
 */
public final class ClientConstructEvents {
	/**
	 * Конструкция у игрока целиком: все её блоки и блок-сущности уже здесь, и то, что на ней {@linkplain ConstructData#shown показано}, тоже.
	 * Бывает это не только когда её собрали: приплыла издалека, игрок вошёл в мир, отвалился кусок.
	 */
	public static final Event<Appeared> APPEARED = EventFactory.createArrayBacked(Appeared.class,
			listeners -> construct -> Faults.each(listeners, one -> one.appeared(construct)));

	/**
	 * Её здесь больше нет: уплыла, села, рассыпалась, или игрок ушёл из этого мира. На каждый {@link #APPEARED} приходится ровно один. Где она
	 * была, ещё можно спросить, а блоков её уже нет.
	 */
	public static final Event<Gone> GONE = EventFactory.createArrayBacked(Gone.class,
			listeners -> construct -> Faults.each(listeners, one -> one.gone(construct)));

	/**
	 * Рисуется всё, что не блоки: самое время добавить своё, см. {@link Scene}. С шейдер-паком за кадр могут позвать и дважды: ещё раз — для
	 * {@linkplain Scene#shadow теней}.
	 */
	public static final Event<Draw> DRAW = EventFactory.createArrayBacked(Draw.class,
			listeners -> scene -> Faults.each(listeners, one -> one.draw(((Sketch) scene).anew())));

	private ClientConstructEvents() {
	}

	@FunctionalInterface
	public interface Appeared {
		void appeared(Construct construct);
	}

	@FunctionalInterface
	public interface Gone {
		void gone(Construct construct);
	}

	@FunctionalInterface
	public interface Draw {
		void draw(Scene scene);
	}
}
