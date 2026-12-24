package dev.dragonfly.client.rubble;

import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;

/** Искра: стружка металла, раскалённая ударом. Остывая, краснеет. */
final class Spark extends Bit {
	/** Полтолщины, блоков. */
	final float thick;

	Spark(double x, double y, double z, double wayX, double wayY, double wayZ, RandomSource random) {
		super(x, y, z, wayX, wayY, wayZ, 7 + random.nextInt(18));
		thick = Mth.nextFloat(random, 0.008f, 0.022f);
	}

	/** Цвет раскалённого железа: белый, жёлтый, оранжевый, вишнёвый. */
	int color(float part) {
		float cold = gone(part);
		int red = (int) (255 * Mth.clamp(1.9f - 1.3f * cold, 0, 1)), green = (int) (255 * Mth.clamp(1.02f - 1.05f * cold, 0.08f, 1)), blue = (int) (255 * Mth.clamp(0.72f - 1.9f * cold, 0.02f, 1));
		return red << 16 | green << 8 | blue;
	}

	float film(float part) {
		return Math.min(2.5f * (1 - gone(part)), 1);
	}
}
