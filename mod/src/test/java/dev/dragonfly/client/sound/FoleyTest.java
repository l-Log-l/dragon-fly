package dev.dragonfly.client.sound;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Звук собирается по законам: крупнее — ниже и дольше, мягче — глуше, эхо приходит вовремя. */
class FoleyTest {
	private static final int RATE = 44100;
	private static final double[] NOTHING = {};

	/** Стук, похожий на записанный: шум, который быстро гаснет. {@code bright} — докуда в нём есть верх, Гц. */
	private static Take knock(long seed, double bright, double lasts) {
		Random random = new Random(seed);
		float[] raw = new float[RATE / 2];
		double low = 0, lower = 0, soak = 1 - Math.exp(-2 * Math.PI * bright / RATE);
		for (int i = 0; i < raw.length; i++) {
			low += soak * (random.nextGaussian() - low);
			lower += soak * (low - lower);
			raw[i] = (float) (0.3 * lower * Math.exp(-i / (lasts * RATE)));
		}
		return Take.of(raw, RATE);
	}

	private static Voice voice(double hard, boolean crumbles) {
		return Voice.of(List.of(knock(1, 2000, 0.03), knock(2, 2500, 0.04)), List.of(knock(3, 1500, 0.02)), crumbles ? List.of(knock(4, 4000, 0.05)) : List.of(), 1,
				new Voice.Nature(hard, hard < 0.3 ? 1 : 0, true));
	}

	private static final Foley.Depth DEPTH = new Foley.Depth(List.of(knock(5, 100, 0.08)), List.of(knock(6, 150, 0.1)));

	/** Середина спектра, Гц. */
	private static double bright(Tape tape) {
		double steep = 0, all = 0;
		for (int i = 1; i < tape.end(); i++) {
			double step = tape.data[i] - tape.data[i - 1];
			steep += step * step;
			all += tape.data[i] * tape.data[i];
		}
		return Tape.RATE / (2 * Math.PI) * Math.sqrt(steep / all);
	}

	/** Громкость этих долей секунды. */
	private static double level(Tape tape, double from, double to) {
		double sum = 0;
		int start = (int) (from * Tape.RATE), end = (int) (to * Tape.RATE);
		for (int i = start; i < end; i++) {
			sum += tape.data[i] * tape.data[i];
		}
		return Math.sqrt(sum / (end - start));
	}

	/** Мёртвая тишина и щелчок: по ним видно всё, что добавляет место. */
	private static Tape click() {
		Tape tape = new Tape(3);
		float[] data = new float[48];
		for (int i = 0; i < data.length; i++) {
			data[i] = (float) Math.sin(Math.PI * i / data.length);
		}
		tape.add(data);
		return tape;
	}

	/** Что бы ни упало — от камешка до горы, быстро или медленно, — звук выходит целым и ненулевым. */
	@Test
	void anythingMayFall() {
		Random random = new Random(7);
		for (double energy = 10; energy < 1e13; energy *= 30) {
			for (double speed = 0.05; speed < 900; speed *= 9) {
				for (double hard : new double[] {0, 0.25, 1}) {
					Blow blow = new Blow(energy, 2 * energy / (speed * speed));
					Voice ground = voice(hard, hard > 0), fallen = voice(0.95, true);
					double soft = Foley.soft(ground, fallen);
					for (Tape tape : List.of(Foley.strike(blow, ground, fallen, random), Foley.strike(blow, ground, Voice.NONE, random), Foley.strike(blow, Voice.NONE, fallen, random),
							Foley.thump(blow, DEPTH, soft, random))) {
						assertTrue(tape.loud() > 1e-4 && tape.loud() < 100 && tape.seconds() > 0.02, energy + " Дж, " + speed + " б/с, твёрдость " + hard + ": " + tape.loud());
						assertTrue(tape.master().length == tape.end());
					}
				}
			}
		}
		Tape crushed = new Tape(2.2);
		for (int blocks : new int[] {1, 3, 200, 100_000}) {
			Foley.crush(crushed, voice(1, true), blocks, 0, 1, random);
			assertTrue(crushed.loud() > 0.1 && crushed.loud() < 100, blocks + " блоков: " + crushed.loud());
		}
	}

	@Test
	void silentThingsOnlyShakeTheGround() {
		Tape tape = Foley.strike(new Blow(1e6, 1e4), Voice.NONE, Voice.NONE, new Random(1));
		assertEquals(0, tape.master().length);
		assertNull(Take.of(new float[RATE], RATE));
		assertNull(Take.of(new float[3], RATE));
	}

	/** Это про само тело; крошка от размера упавшего не меняется, поэтому здесь её нет. */
	@Test
	void biggerIsLowerAndLonger() {
		Voice stone = voice(0.95, false);
		double[] bright = new double[3], lasts = new double[3];
		double[] masses = {300, 7e4, 2e7};
		for (int i = 0; i < 3; i++) {
			for (int seed = 0; seed < 8; seed++) {
				Tape tape = Foley.strike(new Blow(masses[i] * 200, masses[i]), stone, stone, new Random(seed));
				bright[i] += bright(tape) / 8;
				lasts[i] += tape.seconds() / 8;
			}
		}
		assertTrue(bright[0] > 1.3 * bright[1] && bright[1] > 1.3 * bright[2], "%.0f, %.0f, %.0f Гц".formatted(bright[0], bright[1], bright[2]));
		assertTrue(lasts[0] < lasts[1] && lasts[1] < lasts[2], "%.2f, %.2f, %.2f с".formatted(lasts[0], lasts[1], lasts[2]));
	}

	@Test
	void softIsDull() {
		Blow blow = new Blow(1.4e7, 7e4);
		double hard = 0, soft = 0;
		for (int seed = 0; seed < 8; seed++) {
			hard += bright(Foley.strike(blow, voice(0.95, true), voice(0.95, true), new Random(seed)));
			soft += bright(Foley.strike(blow, voice(0.1, false), voice(0.95, true), new Random(seed)));
		}
		assertTrue(soft < 0.7 * hard, "%.0f против %.0f".formatted(soft / 8, hard / 8));
	}

	/** Вдвое медленнее — вдвое длиннее, а куски записи не вылезают за её края. */
	@Test
	void slowerIsLonger() {
		Take take = knock(9, 1000, 0.05);
		Tape own = new Tape(3), slow = new Tape(3);
		own.add(take, 1, 0, 1);
		slow.add(take, 0.5, 0, 1);
		assertEquals(2, slow.seconds() / own.seconds(), 0.01);
		assertEquals(2, bright(own) / bright(slow), 0.1);
		for (Take.Grain grain : take.grains) {
			assertTrue(grain.from() >= Take.EDGE && grain.to() <= take.data.length - Take.EDGE && grain.gain() > 0 && Double.isFinite(grain.gain()));
			Tape bit = new Tape(0.5);
			bit.add(grain, 4.5, 0.49, 1);
			assertTrue(bit.end() <= bit.data.length);
		}
	}

	@Test
	void fourierComesBack() {
		Fourier fourier = new Fourier(1 << 12);
		Random random = new Random(3);
		float[] re = new float[fourier.size], im = new float[fourier.size];
		for (int i = 0; i < re.length; i++) {
			re[i] = (float) random.nextGaussian();
			im[i] = (float) random.nextGaussian();
		}
		float[] a = re.clone(), b = im.clone();
		fourier.run(a, b);
		fourier.back(a, b);
		for (int i = 0; i < re.length; i++) {
			assertEquals(re[i], a[i], 1e-4);
			assertEquals(im[i], b[i], 1e-4);
		}
	}

	/** Эхо от одной стены приходит в своё время, а до него тихо. */
	@Test
	void theEchoComesInTime() {
		for (boolean rings : new boolean[] {true, false}) {
			Tape tape = click(), other = new Tape(0);
			new Room(new Room.Echo(new double[] {0.4}, new double[] {0.3}, 100, 0.12, 0), rings, new Random(2)).ring(tape, other);
			double before = level(tape, 0.05, 0.38), echo = level(tape, 0.39, 0.42), after = level(tape, 0.45, 0.6), itself = level(tape, 0, 0.03);
			assertTrue(echo > 20 * before && echo > 20 * after, "до %.5f, эхо %.5f, после %.5f".formatted(before, echo, after));
			assertTrue(echo > 0.2 * itself && echo < 0.4 * itself, "эхо %.4f, а сам звук %.4f".formatted(echo, itself));
		}
	}

	/** Отзвук слабеет в тысячу раз ровно за столько, сколько сказано. */
	@Test
	void theTailFades() {
		Tape tape = click();
		new Room(new Room.Echo(NOTHING, NOTHING, 6, 1.5, 0.6), true, new Random(4)).ring(tape, new Tape(0));
		double fell = 20 * Math.log10(level(tape, 0.2, 0.35) / level(tape, 0.95, 1.1));
		// за полсекунды — двадцать децибел с небольшим: верх уходит ещё быстрее
		assertTrue(fell > 28 && fell < 40, fell + " дБ за 0,75 с");
	}

	@Test
	void wallsAndDistanceTakeTheTop() {
		double last = Double.MAX_VALUE;
		for (Way way : List.of(Way.NEAR, new Way(60, 0, null), new Way(60, 2, null), new Way(200, 5, null))) {
			Tape tape = new Tape(1);
			tape.add(knock(8, 8000, 0.1), 1, 0, 1);
			way.carry(tape, new Tape(0));
			assertTrue(bright(tape) < 0.85 * last, way.toString());
			last = bright(tape);
		}
	}
}
