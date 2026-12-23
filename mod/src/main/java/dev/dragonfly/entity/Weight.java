package dev.dragonfly.entity;

import net.minecraft.world.entity.Entity;

/** Сколько существо весит. */
public final class Weight {
	/** кг в блоке коробки существа: человек ростом 1,8 и шириной 0,6 весит 70 кг. */
	private static final float DENSITY = 108;

	private Weight() {
	}

	public static float of(Entity entity) {
		float width = entity.getBbWidth();
		return width * width * entity.getBbHeight() * DENSITY;
	}

	/** Вместе со всеми, кто на нём. */
	public static float laden(Entity entity) {
		float weight = of(entity);
		for (Entity passenger : entity.getIndirectPassengers()) {
			weight += of(passenger);
		}
		return weight;
	}
}
