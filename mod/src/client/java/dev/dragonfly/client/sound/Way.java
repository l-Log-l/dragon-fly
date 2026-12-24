package dev.dragonfly.client.sound;

import org.jspecify.annotations.Nullable;

/**
 * Как звук слышно оттуда, где стоит игрок.
 *
 * @param far     сколько до него блоков
 * @param through сколько блоков стены по дороге
 * @param room    чем отвечает место; {@code null} — ничем
 */
record Way(double far, double through, @Nullable Room room) {
	/** Рядом и в чистом поле. */
	static final Way NEAR = new Way(0, 0, null);

	/** Кладёт на обе дорожки всё, что случилось со звуком по пути. */
	void carry(Tape top, Tape low) {
		// даль и стены съедают верх, и тем сильнее, чем их больше; басы проходят почти целиком
		double most = 18000 * Math.exp(-far / 70);
		if (most < 15000) {
			top.low(Math.max(most, 250));
		}
		if (through > 0) {
			top.low(Math.max(7000 * Math.pow(0.55, through), 250)).low(Math.max(9000 * Math.pow(0.6, through), 300));
		}
		if (room != null) {
			room.ring(top, low);
		}
	}
}
