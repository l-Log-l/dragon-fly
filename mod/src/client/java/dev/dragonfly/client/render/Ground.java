package dev.dragonfly.client.render;

import java.util.function.Supplier;
import net.minecraft.client.renderer.chunk.RenderRegionCache;

/**
 * Секция мира, как её видят {@link Swap подмена картинки} и {@link Ghost севшая конструкция}. У игры это одна секция, у Sodium — другая, а
 * спрашивают у них одно и то же. Пока её держат, новые сетки она собирает, но не показывает.
 */
public interface Ground {
	/** Её больше нет. */
	long NOWHERE = Long.MIN_VALUE;

	/** Какое место она показывает: у игры секция, бывает, переезжает. */
	long dragonfly$node();

	/** Есть ли в ней сейчас что показывать. */
	boolean dragonfly$shows();

	/** Сменилось ли в ней то, чего она ещё не начинала собирать. */
	boolean dragonfly$dirty();

	/** Сколько сеток она собрала за всё время. */
	int dragonfly$built();

	/** Сколько из них уже показала. */
	int dragonfly$shown();

	/** Начинает собирать: ту, которой не видно, никто другой собирать не станет. */
	void dragonfly$order(Supplier<RenderRegionCache> cache);

	/** @return {@code false} — её держат так давно, что пора показать хоть что-нибудь новое */
	boolean dragonfly$hold(Swap swap, double now);

	/** Больше её не держит. Отпустили все — показывает последнее, что собрала. */
	void dragonfly$show(Swap swap);
}
