package dev.dragonfly.construct;

import net.minecraft.util.Mth;

/**
 * Как тяжёлый удар отдаётся вокруг: докуда его слышно и как вздрагивает земля под ногами.
 *
 * <p>Дрожь — по замерам на стройках, где грунт уплотняют, роняя на него груз (P. W. Mayne, 1985): у самого места удара земля движется впятеро
 * медленнее груза, а дальше эта скорость падает как расстояние в степени −1,7. Человек чувствует её порядками, как и громкость.
 *
 * @param energy сколько энергии отнял удар, Дж
 * @param mass   сколько при этом остановилось, кг
 */
public record Tremor(double energy, double mass) {
	/** Удар слабее — обычный стук: ни грохота, ни дрожи от него нет, Дж. Столько у блока камня, упавшего с одного блока. */
	public static final double LEAST = 3e4;
	/** Дальше ничего не слышно и не чувствуется, блоков. */
	public static final double FAR = 256;
	/** Блок камня: по нему меряют, велико ли то, что упало, кг. */
	private static final double STONE = 2500;
	/** Дрожь слабее этой, одиночную, человек не замечает, блоков/с. А в тысячу раз сильнее — это уже землетрясение. */
	private static final double NOTICED = 0.0015, DECADES = 3;
	private static final double FADES = 1.7;
	/** Тише этого удар не слышен, Дж. */
	public static final double QUIET = 10;
	/** Удар силой в {@link #LEAST} слышно за столько блоков. Дальше расстояние растёт с энергией медленно: впятеро — в тысячу раз сильнее. */
	private static final double CARRIES = 24, GROWS = 0.22;
	/** Во сколько раз дальше уходит его низ. */
	private static final double DEEPER = 1.6;
	/** Ближе этого слышно всё, что вообще слышно, блоков. */
	private static final double CLOSE = 10;

	/** Докуда его слышно, блоков. */
	public double carries() {
		return energy < QUIET ? 0 : Mth.clamp(CARRIES * Math.pow(energy / LEAST, GROWS), CLOSE, FAR);
	}

	/** Докуда слышно низ, блоков: у слабого удара отдельно его нет. */
	public double rumbles() {
		return energy < LEAST ? 0 : Math.min(DEEPER * carries(), FAR);
	}

	/** Громкость у самого места удара, от 0 до 1. Слух различает силы по порядкам, а не по джоулям. */
	public double loud() {
		return energy < QUIET ? 0 : Math.min(0.1 + 0.18 * Math.log10(energy / QUIET), 1);
	}

	/** Половина ширины того, что упало, блоков: на столько пыль разлетается в стороны. */
	public double size() {
		return Mth.clamp(0.6 * Math.cbrt(mass / STONE), 0.6, 24);
	}

	/** Скорость, с которой вздрагивает земля на таком расстоянии, блоков/с. */
	private double shake(double distance) {
		double radius = 0.0492 * Math.cbrt(mass), speed = Math.sqrt(2 * energy / mass);
		return 0.2 * speed * Math.pow(Math.max(distance / radius, 1), -FADES);
	}

	/** Как сильно это чувствуется: 0 — никак, 1 — сильнее не бывает. Мелочь, даже под самыми ногами, почти не трясёт. */
	public double felt(double distance) {
		double part = Mth.clamp(Math.log10(shake(distance) / NOTICED) / DECADES, 0, 1);
		return part * part * Mth.clamp(Math.log10(energy / LEAST) / 2.5, 0, 1);
	}

	/** Сколько раз в секунду качнёт: чем больше упало, тем реже. */
	public double rate() {
		return 14 * Math.pow(energy / LEAST, -0.06);
	}

	/** За столько секунд дрожь слабеет в {@code e} раз. */
	public double fade() {
		return Math.min(0.25 * Math.pow(energy / LEAST, 0.08), 0.8);
	}

	/** Дальше отсюда этого удара уже никто не заметит, блоков. */
	public double reach() {
		if (energy < LEAST) {
			return carries();
		}
		double radius = 0.0492 * Math.cbrt(mass);
		return Mth.clamp(radius * Math.pow(Math.max(shake(0) / NOTICED, 1), 1 / FADES), rumbles(), FAR);
	}
}
