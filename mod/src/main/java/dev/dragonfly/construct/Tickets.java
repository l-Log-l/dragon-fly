package dev.dragonfly.construct;

import dev.dragonfly.DragonFly;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

/** Билеты, которые держат чанки загруженными, пока конструкция кому-то нужна. */
public final class Tickets {
	/** С таким радиусом сам чанк готов ко всему, а соседние — принять блок. */
	static final int RADIUS = 2;

	/** Чанк двора загружен. */
	static final TicketType YARD = register("yard", 0, TicketType.FLAG_LOADING);
	/** И в нём всё тикает. */
	static final TicketType LIVE = register("live", 0, TicketType.FLAG_SIMULATION);
	/** Чанк мира под конструкцией: без него ей не сдвинуться, а тем, кто на ней, негде быть. */
	static final TicketType HULL = register("hull", 0, TicketType.FLAG_LOADING);
	/** Чанк мира, рельефа которого ждёт движок. Пока он не загружен, билет не истекает. */
	private static final TicketType WANTED = register("wanted", 40, TicketType.FLAG_LOADING);

	private Tickets() {
	}

	/** @param timeout сколько тиков билет действует; 0 — пока не заберут */
	private static TicketType register(String name, long timeout, int flags) {
		return Registry.register(BuiltInRegistries.TICKET_TYPE, DragonFly.id(name), new TicketType(timeout, flags));
	}

	/** Загружает чанк мира ненадолго: без него кораблю не полететь. Если корабль там останется, дальше чанк держит {@link #HULL}. */
	public static void want(ServerLevel level, ChunkPos chunk) {
		level.getChunkSource().addTicketWithRadius(WANTED, chunk, RADIUS);
	}

	/** Вызов регистрирует билеты, пока реестры ещё открыты. */
	public static void register() {
	}
}
