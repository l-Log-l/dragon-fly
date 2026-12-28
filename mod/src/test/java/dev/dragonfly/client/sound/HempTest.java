package dev.dragonfly.client.sound;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** Верёвка скрипит, трещит и рвётся, но не поёт. */
class HempTest {
	private static final int VOICES = 16;
	private static final Map<String, Function<Random, Tape>> ALL = new LinkedHashMap<>();

	static {
		ALL.put("скрип лёгкой", random -> Hemp.creak(0.1, 0.5, random));
		ALL.put("скрип тяжёлой", random -> Hemp.creak(0.9, 0.3, random));
		ALL.put("скрип быстрой", random -> Hemp.creak(0.5, 1, random));
		ALL.put("треск", random -> Hemp.crackle(5, 0, random));
		ALL.put("треск у обрыва", random -> Hemp.crackle(8, 1, random));
		ALL.put("рывок", random -> Hemp.jerk(0.6, random));
		ALL.put("сильный рывок", random -> Hemp.jerk(1, random));
		ALL.put("обрыв", random -> Hemp.snap(0.2, true, random));
		ALL.put("сильный обрыв", random -> Hemp.snap(1, true, random));
		ALL.put("свист", random -> Hemp.snap(0.6, false, random));
	}

	private interface Measure {
		double of(Tape tape);
	}

	private static double average(Function<Random, Tape> voice, Measure measure) {
		double sum = 0;
		for (int seed = 0; seed < VOICES; seed++) {
			sum += measure.of(voice.apply(new Random(seed)));
		}
		return sum / VOICES;
	}

	private static boolean sings(double peak, double repeats) {
		return peak > 14 || repeats > 0.5;
	}

	/** Ноты нет ни в одном голосе; а вот если её подмешать вполсилы, она находится в каждом — значит, искать мы умеем. */
	@Test
	void aRopeNeverSings() {
		ALL.forEach((name, voice) -> {
			double peak = average(voice, Meter::peak), repeats = average(voice, Meter::repeats);
			assertTrue(!sings(peak, repeats), "%s поёт: пик %.1f дБ, повтор %.2f".formatted(name, peak, repeats));
			Function<Random, Tape> sung = random -> Meter.sung(voice.apply(random), 220 * Math.pow(2, 3.5 * random.nextDouble()), 0.5);
			double itsPeak = average(sung, Meter::peak), itsRepeats = average(sung, Meter::repeats);
			assertTrue(sings(itsPeak, itsRepeats), "%s: нота не нашлась, пик %.1f дБ, повтор %.2f".formatted(name, itsPeak, itsRepeats));
			System.out.printf("ГОЛОС %s: пик %.1f дБ, повтор %.2f; с нотой %.1f дБ, %.2f%n", name, peak, repeats, itsPeak, itsRepeats);
		});
	}

	@Test
	void aHeavyLoadCreaksLower() {
		double light = average(random -> Hemp.creak(0, 0.4, random), Meter::bright), half = average(random -> Hemp.creak(0.5, 0.4, random), Meter::bright),
				heavy = average(random -> Hemp.creak(1, 0.4, random), Meter::bright);
		assertTrue(light > 1.12 * half && half > 1.12 * heavy, "%.0f, %.0f, %.0f Гц".formatted(light, half, heavy));
	}

	/** Перед обрывом среди мелких тресков всё чаще один громкий: пик над общей громкостью тот же, а громкость растёт. */
	@Test
	void theLastFibersCrackLouder() {
		double far = average(random -> Hemp.crackle(6, 0, random), Tape::loud), close = average(random -> Hemp.crackle(6, 1, random), Tape::loud);
		assertTrue(close > 2 * far, "%.3f и %.3f".formatted(far, close));
	}

	/** Лопнувшая щёлкает, а отпущенная у самого узла только свистит: резких пиков у неё нет. */
	@Test
	void aFreedRopeOnlySwishes() {
		Measure sharp = tape -> tape.peak() / tape.loud();
		double torn = average(random -> Hemp.snap(0.6, true, random), sharp), freed = average(random -> Hemp.snap(0.6, false, random), sharp);
		assertTrue(torn > 1.4 * freed && freed < 4.5, "%.1f и %.1f".formatted(torn, freed));
	}

	@Test
	void anyRopeSounds() {
		Random random = new Random(3);
		for (double much = 0; much <= 1; much += 0.125) {
			for (Tape tape : new Tape[] {Hemp.creak(much, random.nextDouble(), random), Hemp.crackle(1 + random.nextInt(12), much, random), Hemp.jerk(much, random), Hemp.snap(much, true, random),
					Hemp.snap(much, false, random)}) {
				assertTrue(tape.loud() > 5e-3 && tape.peak() < 5 && tape.seconds() > 0.05 && tape.seconds() < 1, "%.3f, %.3f, %.2f с".formatted(tape.loud(), tape.peak(), tape.seconds()));
			}
		}
	}
}
