package dev.dragonfly.client.sound;

import java.util.List;
import java.util.Random;
import java.util.stream.Stream;

/**
 * Голос одного вещества — записи, которыми о нём говорит сама игра.
 *
 * @param strong как оно ломается
 * @param light  как по нему стучат, ставят его и ходят
 * @param rough  во что оно крошится: камень — в щебень, бревно — в щепки
 * @param grains отдельные стуки из всех этих записей: ими звучат осколки
 * @param pitch  во сколько раз выше игра играет эти записи
 * @param nature какое оно на удар
 */
record Voice(List<Take> strong, List<Take> light, List<Take> rough, List<Take.Grain> grains, double pitch, Nature nature) {
	/**
	 * Свойства вещества, от которых зависит звук; все от 0 до 1.
	 *
	 * @param hard  насколько твёрдое: о мягкое твёрдое не звенит
	 * @param loose насколько рыхлое: звучат в нём песчинки и листья, а они не крупнее, если упало большое
	 * @param own   сколько в осколках его собственного голоса: железо целиком стучит глухо, а куски его лязгают
	 */
	record Nature(double hard, double loose, boolean own) {
	}

	static final Voice NONE = new Voice(List.of(), List.of(), List.of(), List.of(), 1, new Nature(1, 0, true));

	static Voice of(List<Take> strong, List<Take> light, List<Take> rough, double pitch, Nature nature) {
		Stream<List<Take>> bits = nature.own || rough.isEmpty() ? Stream.of(strong, light, rough) : Stream.of(rough);
		List<Take.Grain> grains = bits.flatMap(List::stream).flatMap(take -> take.grains.stream()).toList();
		return new Voice(strong, light.isEmpty() ? strong : light, rough, grains, pitch, nature);
	}

	double hard() {
		return nature.hard;
	}

	/** Молчит то, у чего в игре записей нет. */
	boolean silent() {
		return strong.isEmpty() || grains.isEmpty();
	}

	/** @param force насколько сильно ударили: от слабого вещество стучит, от сильного ломается */
	Take pick(Random random, double force) {
		return any(random.nextDouble() < force ? strong : light, random);
	}

	/** Как оно трещит: своим голосом или крошкой. */
	Take crack(Random random) {
		return any(rough.isEmpty() || random.nextInt(5) < 2 ? strong : rough, random);
	}

	Take.Grain grain(Random random) {
		return any(grains, random);
	}

	static <T> T any(List<T> from, Random random) {
		return from.get(random.nextInt(from.size()));
	}
}
