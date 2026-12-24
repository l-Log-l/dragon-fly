package dev.dragonfly.client.sound;

import java.util.List;
import java.util.Random;

/**
 * Звук удара, собранный из записей самой игры. Записи у неё — это стук одного блока, а всё остальное даёт физика:
 *
 * <ul><li>вещь крупнее в несколько раз звучит во столько же раз ниже и дольше — то же самое, что запись, пущенная медленнее;</li>
 * <li>большое ударяется не разом, а многими местами, одно за другим;</li>
 * <li>о мягкое твёрдое ударяется дольше, и верх пропадает;</li>
 * <li>сломанные блоки хрустят каждый своим голосом, а осколки стучат, пока не улягутся.</li></ul>
 *
 * <p>Слои — удар, толчок, хруст, осколки — те же, из каких собирают звук разбитого стекла в «The Last of Us Part II».
 */
final class Foley {
	/** Записи, в которых есть настоящий низ: у голосов блоков его почти нет. */
	record Depth(List<Take> thump, List<Take> roar) {
	}

	/** Какой громкости становится готовый звук: у слабого удара и у самого сильного. */
	record Loudness(double weak, double strong) {
		double at(double power) {
			return decibels(weak + (strong - weak) * power);
		}
	}

	private static final Loudness TOP = new Loudness(-15, -10), LOW = new Loudness(-27, -8);

	/** Мягкое глушит удар, но не толчок. */
	static double top(Blow blow, double soft) {
		return TOP.at(blow.power()) * decibels(-5 * soft);
	}

	static double low(Blow blow) {
		return LOW.at(blow.power());
	}

	/** Какой громкости хруст стольких блоков разом. */
	static double crushed(int blocks) {
		return decibels(Math.min(-17 + 1.1 * Math.log(1 + blocks) / Math.log(2), -9));
	}

	/** Громкость осколка, который ударился так, что стучит как целый блок. */
	static final double BIT = 0.16;

	/** Во сколько раз осколок тише блока. {@code heavy} — насколько он тяжелее каменного, {@code size} — его ширина, блоков, {@code speed} — блоков в секунду. */
	static double knock(double heavy, double size, double speed) {
		return 0.5 * heavy * Math.pow(size / 0.12, 1.3) * Math.pow(speed / 8, 1.1);
	}

	private Foley() {
	}

	private static double about(Random random, double spread) {
		return Math.exp(random.nextGaussian() * spread);
	}

	private static double between(Random random, double from, double to) {
		return from + (to - from) * random.nextDouble();
	}

	private static double decibels(double value) {
		return Math.pow(10, value / 20);
	}

	/** Удар: голоса того, обо что ударилось, и того, что ударилось. */
	static Tape strike(Blow blow, Voice ground, Voice fallen, Random random) {
		Tape tape = new Tape(1.8);
		if (ground.silent() && fallen.silent()) {
			return tape;
		}
		if (ground == fallen || fallen.silent()) {
			body(tape, blow, ground, 1, ground.hard(), random);
		} else if (ground.silent()) {
			body(tape, blow, fallen, 1, fallen.hard(), random);
		} else {
			// твёрдому о мягкое не от чего зазвенеть, а мягкое под твёрдым хрустит
			body(tape, blow, ground, 0.45 + 0.55 * fallen.hard(), fallen.hard(), random);
			body(tape, blow, fallen, 0.2 + 0.65 * ground.hard(), ground.hard(), random);
		}
		return tape;
	}

	/** Насколько мягко приняло: мягкое тормозит упавшее не сразу, а по дороге вглубь. */
	static double soft(Voice ground, Voice fallen) {
		return 1 - Math.min(ground.silent() ? 1 : ground.hard(), fallen.silent() ? 1 : fallen.hard());
	}

	/** Одно из двух тел: стук многими местами и треск. */
	private static void body(Tape tape, Blow blow, Voice voice, double gain, double against, Random random) {
		double power = blow.power(), size = blow.size(), quick = Math.max(blow.speed(), 0.5);
		// касаются друг друга они одинаково долго, и решает это тот, кто мягче
		double stiff = Math.min(voice.hard(), against), loose = voice.nature().loose();
		double base = Math.clamp(0.92 * voice.pitch() * Math.pow(size, -0.38 * (1 - 0.7 * loose)), 0.2, 1.7);
		int hits = (int) Math.clamp(Math.round(1 + 2.4 * size), 1, 24);
		double sinks = (1 - stiff) * Math.min(0.7 * size / quick, 0.16), spread = Math.min(0.008 * Math.pow(size, 0.8) * Math.sqrt(8 / quick) + sinks, 0.2);
		Tape own = new Tape(1.7);
		for (int i = 0; i < hits; i++) {
			// у большого тела звучит и оно само, и всякая мелочь на нём
			boolean detail = i > 0 && random.nextDouble() < 0.4;
			double speed = base * about(random, 0.1) * (detail ? between(random, 1.35, 2.3) : 1);
			own.add(voice.pick(random, 0.25 + 1.1 * power), Math.min(speed, 2.2), i == 0 ? 0 : spread * Math.pow(random.nextDouble(), sinks > 0.01 ? 0.9 : 1.5) + 0.0004 * i,
					(i == 0 ? 1 : between(random, 0.35, 0.95)) * (detail ? 0.5 : 1));
		}
		double loud = own.loud(), top = 1500 * Math.pow(13, stiff) * Math.pow(quick / 5, 0.2);
		if (power > 0.2 && !voice.rough().isEmpty()) {
			Tape crack = new Tape(1.2);
			int cracks = 1 + (int) Math.round(6 * power);
			double pitch = Math.clamp(1.15 * Math.pow(size, -0.16), 0.55, 1.3);
			for (int i = 0; i < cracks; i++) {
				crack.add(voice.crack(random), pitch * about(random, 0.16), i == 0 ? 0 : (spread + 0.09 * power) * random.nextDouble() * random.nextDouble(), i == 0 ? 1 : between(random, 0.3, 0.9));
			}
			crack.high(500);
			// камень о шерсть не трескается, а рыхлое под ним шуршит
			strike(own, top);
			own.add(crack, 0, loud * decibels(-13 + 14 * power - 6 * loose) * (0.12 + 0.88 * against) / crack.loud());
		} else {
			strike(own, top);
		}
		own.vary(random, 0.22).drive(1 + 1.2 * power);
		if (sinks > 0.01) {
			own.swell(0.35 * sinks);
		}
		tape.add(own, 0, gain / own.loud());
	}

	/** О мягкое тело тормозит дольше и глухо; а чем быстрее удар, тем он резче. */
	private static void strike(Tape own, double top) {
		if (top < 16000) {
			own.low(top);
		}
	}

	/** Толчок: дрогнула земля. У огромного за ним идёт гул. {@code soft} — насколько мягкая. */
	static Tape thump(Blow blow, Depth depth, double soft, Random random) {
		double power = blow.power(), size = blow.size();
		Tape tape = new Tape(1 + 3.5 * power, Tape.DEEP), low = new Tape(1.2, Tape.DEEP);
		for (int i = 0; i < 2 && !depth.thump.isEmpty(); i++) {
			low.add(Voice.any(depth.thump, random), Math.clamp(1.25 * Math.pow(size, -0.25) * about(random, 0.09), 0.45, 1.8), i * between(random, 0.002, 0.012), i == 0 ? 1 : 0.6);
		}
		low.low(500 - 240 * soft).high(28).fade(0.12 + 0.1 * power, 0.1 + 0.16 * power).drive(1.2 + 1.6 * power);
		tape.add(low, 0, 1 / low.level());
		if (power > 0.45 && !depth.roar.isEmpty()) {
			Tape roar = new Tape(4, Tape.DEEP);
			roar.add(Voice.any(depth.roar, random), Math.clamp(1.05 * Math.pow(size, -0.14) * about(random, 0.06), 0.5, 1.2), 0, 1);
			roar.low(420).high(26).fade(0.25, 0.25 + 0.9 * power);
			tape.add(roar, 0.012, decibels(-14 + 13 * (power - 0.45) / 0.55) / roar.level());
		}
		return tape;
	}

	/** Хруст: сломалось столько блоков этого вещества. */
	static void crush(Tape tape, Voice voice, int blocks, double at, double gain, Random random) {
		double many = Math.log(1 + blocks) / Math.log(2);
		int hits = (int) Math.clamp(Math.round(1.5 + 3 * many), 2, 20), bits = (int) Math.clamp(Math.round(9 * many), 4, 60);
		double base = Math.clamp(0.85 * voice.pitch() * Math.pow(blocks, -0.07), 0.35, 1.5), lasts = 0.05 + 0.05 * many;
		Tape own = new Tape(1.8);
		for (int i = 0; i < hits; i++) {
			Take take = i % 2 == 0 ? Voice.any(voice.strong(), random) : voice.crack(random);
			own.add(take, Math.min(base * about(random, 0.12) * (random.nextInt(3) == 0 ? between(random, 1.2, 1.7) : 1), 2), i == 0 ? 0 : lasts * Math.pow(random.nextDouble(), 1.3), between(random, 0.4, 1));
		}
		for (int i = 0; i < bits; i++) {
			scrap(own, voice, 0.02 + (0.25 + 0.05 * many) * Math.pow(random.nextDouble(), 0.8), between(random, 0.12, 0.45), 0.02 + 0.16 * random.nextDouble() * random.nextDouble(), random);
		}
		own.high(70).vary(random, 0.2).drive(1.3);
		tape.add(own, at, gain / own.loud());
	}

	/**
	 * Стукнулся осколок.
	 *
	 * @param size его ширина, блоков: мелкий щёлкает высоко и коротко
	 */
	static void scrap(Tape tape, Voice voice, double at, double gain, double size, Random random) {
		Take.Grain grain = voice.grain(random);
		// выше семи тысяч герц это был бы уже не стук, а свист
		double most = Math.max(7000 / Math.max(grain.bright(), 200), 1);
		tape.add(grain, Math.min(voice.pitch() * Math.pow(Math.max(size, 0.02) / 0.5, -0.45) * about(random, 0.14), Math.min(most, 4.5)), at, gain);
	}
}
