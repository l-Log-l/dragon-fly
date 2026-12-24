package dev.dragonfly.construct;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Как послушна ноша грави-пушки: лёгкая идёт за рукой сразу, тяжёлая плывёт следом.
 *
 * @param pace какую долю оставшегося пути проходить за секунду
 * @param push с каким ускорением её разгонять и тормозить, блоков/с²
 * @param most быстрее чего не вести, блоков в секунду
 */
record Grasp(double pace, double push, double most) {
	/** Легче первого — пушинка, тяжелее второго — еле движется, кг. Между ними на глаз заметно не сколько килограммов, а во сколько раз. */
	private static final double LIGHT = 2e3, HEAVY = 2e8;
	/** Быстрее она не вертится, радиан в секунду. */
	private static final double WHIRL = 10;
	/** Скорость велят раз в тик, и ещё тик моторы к ней идут, секунд. */
	private static final double TICK = 0.05;

	static Grasp of(double weight) {
		double light = lightness(weight);
		return new Grasp(Mth.lerp(light, 2, 10), Mth.lerp(light, 6, 40), Mth.lerp(light, 8, 60));
	}

	/** Единица — легче некуда, ноль — тяжелее некуда. */
	static double lightness(double weight) {
		return 1 - Mth.clamp(Math.log(weight / LIGHT) / Math.log(HEAVY / LIGHT), 0, 1);
	}

	/**
	 * С какой скоростью идти, когда осталось столько. Вблизи — тем медленнее, чем ближе, а издалека — так, чтобы успеть затормозить:
	 * иначе тяжёлая ноша проскочила бы мимо и закачалась. На торможение со скорости v уходит {@code v² / 2a} и ещё путь за тик, пока
	 * моторы сбрасывают её до новой. Одно переходит в другое без рывка: там, где и скорость, и её убыль у них равны.
	 */
	double speed(double left) {
		double meet = push * (1 / pace - TICK);
		if (pace * left <= meet) {
			return Math.min(pace * left, most);
		}
		double brake = left - meet / pace + meet * (meet / (2 * push) + TICK);
		return Math.min(push * (Math.sqrt(TICK * TICK + 2 * brake / push) - TICK), most);
	}

	/** Скорость вдоль этого пути. */
	Vec3 along(Vec3 way) {
		double left = way.length();
		return left < 1e-9 ? Vec3.ZERO : way.scale(speed(left) / left);
	}

	/** То же для поворота. {@code arm} — как далеко от оси самый дальний её край: быстрее, чем по прямой, не пойдёт и он. */
	Grasp round(double arm) {
		return new Grasp(pace, push / arm, Math.min(most / arm, WHIRL));
	}
}
