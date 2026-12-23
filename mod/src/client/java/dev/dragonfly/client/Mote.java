package dev.dragonfly.client;

import net.minecraft.client.particle.Particle;

/**
 * Частица у блоков конструкции живёт во дворе вместе с ними: ложится на палубу, едет с ней и знает её свет. Видно её в мире, а
 * улетев от конструкции, она остаётся там насовсем, со скоростью, которую ей дал корабль: так за ним тянется дым.
 */
public interface Mote {
	static Mote of(Particle particle) {
		return (Mote) particle;
	}

	/** Родилась в мире, но у самых блоков конструкции: дальше она с ними. */
	void dragonfly$board();

	/** Перед тиком: не улетела ли она. */
	void dragonfly$leave();

	/** После тика: место прошлого тика и нынешнее должны быть оба во дворе или оба в мире. */
	void dragonfly$settle();

	/** На время кадра ставит её туда, где её видно. {@code false} — она и так в мире. */
	boolean dragonfly$show(float part);

	void dragonfly$hide();
}
