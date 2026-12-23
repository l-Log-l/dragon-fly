package dev.dragonfly.construct;

import dev.dragonfly.DragonFly;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.TicketType;

/** Билеты, которые держат чанки загруженными, пока конструкция кому-то нужна. */
public final class Tickets {
	/** С таким радиусом сам чанк готов ко всему, а соседние — принять блок. */
	static final int RADIUS = 2;

	/** Чанк двора загружен. */
	static final TicketType YARD = register("yard", TicketType.FLAG_LOADING);
	/** И в нём всё тикает. */
	static final TicketType LIVE = register("live", TicketType.FLAG_SIMULATION);
	/** Чанк мира под конструкцией: без него ей не сдвинуться, а тем, кто на ней, негде быть. */
	static final TicketType HULL = register("hull", TicketType.FLAG_LOADING);

	private Tickets() {
	}

	private static TicketType register(String name, int flags) {
		return Registry.register(BuiltInRegistries.TICKET_TYPE, DragonFly.id(name), new TicketType(TicketType.NO_TIMEOUT, flags));
	}

	/** Вызов регистрирует билеты, пока реестры ещё открыты. */
	public static void register() {
	}
}
