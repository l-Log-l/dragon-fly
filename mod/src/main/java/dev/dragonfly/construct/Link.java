package dev.dragonfly.construct;

import dev.dragonfly.api.physics.Loss;
import dev.dragonfly.engine.EngineWorld;
import dev.dragonfly.engine.protocol.Orders;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Соединение двух мест. Где у него концы и работает ли оно, решает {@link Links}, а какое оно — сам шарнир. */
abstract class Link {
	final UUID uuid;
	Anchor a, b;
	/** Кто его ведёт. */
	Links links;
	/** Номер в движке; 0 — сейчас его там нет. */
	long handle;
	/** Нет ли его уже — или так и не вышло. */
	boolean gone;

	Link(UUID uuid, Anchor a, Anchor b) {
		this.uuid = uuid;
		this.a = a;
		this.b = b;
	}

	/** Заводит его в движке под номером {@link #handle}. Тела обеих конструкций там уже есть; {@code null} — это мир. */
	abstract void put(Orders orders, @Nullable ServerConstruct one, @Nullable ServerConstruct two);

	/** Убирает из движка. */
	abstract void cut(Orders orders);

	/** Узнаёт у движка, в каком он положении, и запоминает: заново его заведут таким же. */
	abstract void look(EngineWorld engine);

	/** Рассказывает модам, что его больше нет. */
	abstract void farewell(Loss why);
}
