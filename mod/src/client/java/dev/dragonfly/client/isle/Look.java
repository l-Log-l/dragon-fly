package dev.dragonfly.client.isle;

import net.minecraft.util.ARGB;
import org.joml.Vector3f;

/**
 * Время суток на островке: откуда светит солнце и какого всё цвета. Свет — настоящий, не экранный: белый лист под солнцем ярче единицы.
 *
 * @param sun откуда светит
 * @param sunInk его свет
 * @param skyInk свет неба, сверху
 * @param groundInk отсвет, снизу
 * @param high небо на экране — вверху, у середины, внизу
 * @param cloud облака
 * @param stars насколько видны звёзды
 */
record Look(Vector3f sun, Vector3f sunInk, Vector3f skyInk, Vector3f groundInk, int high, int middle, int low, int cloud, float stars) {
	static final Look DAWN = new Look(new Vector3f(0.75F, 0.52F, 0.05F), new Vector3f(3, 1.85F, 1), new Vector3f(0.40F, 0.46F, 0.62F), new Vector3f(0.34F, 0.24F, 0.20F),
			0xFF1D4A55, 0xFF6FA59B, 0xFFFFCF9C, 0xFFF6D9BC, 0);
	static final Look DUSK = new Look(new Vector3f(-0.6F, 0.5F, 0.6F), new Vector3f(0.35F, 0.35F, 0.62F), new Vector3f(0.13F, 0.16F, 0.30F), new Vector3f(0.06F, 0.06F, 0.10F),
			0xFF0B1226, 0xFF1D2A4A, 0xFF5A4468, 0xFF4A4A74, 1);

	/** Между двумя: 0 — это, 1 — то. */
	Look to(Look other, float part) {
		if (part <= 0) {
			return this;
		}
		return new Look(mix(sun, other.sun, part).normalize(), mix(sunInk, other.sunInk, part), mix(skyInk, other.skyInk, part), mix(groundInk, other.groundInk, part),
				ARGB.srgbLerp(part, high, other.high), ARGB.srgbLerp(part, middle, other.middle), ARGB.srgbLerp(part, low, other.low), ARGB.srgbLerp(part, cloud, other.cloud),
				stars + (other.stars - stars) * part);
	}

	private static Vector3f mix(Vector3f from, Vector3f to, float part) {
		return from.lerp(to, part, new Vector3f());
	}
}
