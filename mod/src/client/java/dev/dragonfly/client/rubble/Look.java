package dev.dragonfly.client.rubble;

import dev.dragonfly.block.Debris;
import java.util.EnumMap;
import java.util.Map;

/**
 * Как рассыпается вещество. Мера времени — тик, расстояния — блок, а куски меряются точками картинки, в 1/16 блока.
 *
 * @param dust    сколько клубов пыли от одного блока
 * @param thick   насколько они плотные
 * @param pale    насколько пыль светлее самого вещества: порошок рассеивает свет сильнее куска
 * @param lift    с каким ускорением пыль поднимается; тяжёлая оседает
 * @param lasts   сколько она висит
 * @param shape   какие от него куски
 * @param pieces  сколько их от одного блока
 * @param small   самый мелкий
 * @param big     самый крупный
 * @param weight  с каким ускорением они падают
 * @param drag    сколько скорости остаётся у них за тик
 * @param bounce  и после удара о землю
 * @param floats  всплывают ли они
 * @param loose   лежит ли само по себе: такое разлетается, даже если ни один блок не сломан
 */
record Look(float dust, float thick, float pale, float lift, int lasts, Shape shape, int pieces, float small, float big, float weight, float drag, float bounce, boolean floats, boolean loose) {
	enum Shape {
		/** Угловатый кусок. */
		CHUNK,
		/** Длинная щепка. */
		SPLINTER,
		/** Плоский и лёгкий: кружится, падая. */
		FLAKE,
		/** Плоский и прозрачный: вспыхивает на свету. */
		PLATE,
		/** Капля: упав, растекается. */
		BLOB
	}

	private static final Map<Debris, Look> ALL = new EnumMap<>(Debris.class);

	static {
		ALL.put(Debris.STONE, new Look(1.5f, 0.85f, 0.32f, 0.0008f, 75, Shape.CHUNK, 9, 1.2f, 5, 0.045f, 0.98f, 0.32f, false, false));
		ALL.put(Debris.SOIL, new Look(1.1f, 0.8f, 0.38f, 0, 58, Shape.CHUNK, 10, 1.2f, 4.5f, 0.045f, 0.98f, 0.06f, false, true));
		ALL.put(Debris.SAND, new Look(2, 0.85f, 0.16f, -0.0012f, 52, Shape.CHUNK, 20, 0.7f, 1.5f, 0.045f, 0.95f, 0, false, true));
		ALL.put(Debris.GRAVEL, new Look(1.4f, 0.8f, 0.26f, 0, 55, Shape.CHUNK, 14, 1, 3, 0.045f, 0.98f, 0.25f, false, true));
		ALL.put(Debris.WOOD, new Look(0.5f, 0.55f, 0.18f, 0.0008f, 45, Shape.SPLINTER, 10, 4, 13, 0.04f, 0.97f, 0.3f, true, false));
		ALL.put(Debris.METAL, new Look(0.25f, 0.4f, 0, 0.002f, 35, Shape.CHUNK, 6, 1.2f, 4.5f, 0.05f, 0.99f, 0.45f, false, false));
		ALL.put(Debris.GLASS, new Look(0.12f, 0.3f, 0.7f, 0, 24, Shape.PLATE, 14, 2, 8, 0.045f, 0.98f, 0.22f, false, false));
		ALL.put(Debris.ICE, new Look(0.9f, 0.5f, 0.62f, -0.001f, 45, Shape.CHUNK, 11, 1.2f, 5, 0.045f, 0.985f, 0.3f, true, false));
		ALL.put(Debris.SNOW, new Look(2.4f, 0.85f, 0.5f, -0.001f, 65, Shape.CHUNK, 12, 0.8f, 2.6f, 0.018f, 0.9f, 0, false, true));
		ALL.put(Debris.CLOTH, new Look(0.3f, 0.4f, 0.3f, 0, 40, Shape.FLAKE, 9, 1.5f, 5, 0.014f, 0.86f, 0, true, false));
		ALL.put(Debris.LEAVES, new Look(0.2f, 0.4f, 0.2f, 0, 32, Shape.FLAKE, 13, 2, 5, 0.010f, 0.86f, 0, true, true));
		ALL.put(Debris.JELLY, new Look(0, 0, 0, 0, 0, Shape.BLOB, 10, 1.5f, 4.5f, 0.045f, 0.98f, 0.5f, false, false));
		ALL.put(Debris.NOTHING, new Look(0, 0, 0, 0, 0, Shape.CHUNK, 0, 1, 1, 0, 1, 0, false, false));
	}

	static Look of(Debris kind) {
		return ALL.get(kind);
	}
}
