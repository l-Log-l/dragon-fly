package dev.dragonfly.client.sound;

/**
 * Удар: от этих двух чисел зависит, каким он будет на слух.
 *
 * @param energy сколько энергии он отнял, Дж
 * @param mass   сколько при этом остановилось, кг
 */
record Blow(double energy, double mass) {
	/** Блок камня, кг: записи игры — это удары одного блока. */
	private static final double BLOCK = 2500;

	double speed() {
		return Math.sqrt(2 * energy / mass);
	}

	/** Во сколько раз это крупнее одного блока. */
	double size() {
		return Math.clamp(Math.cbrt(mass / BLOCK), 0.15, 30);
	}

	/** Сила на слух: 0 — уронили камешек, 1 — рухнула гора. Слышат её по порядкам, а не по джоулям. */
	double power() {
		return Math.clamp(Math.log10(energy / 1e3) / 6, 0, 1);
	}
}
