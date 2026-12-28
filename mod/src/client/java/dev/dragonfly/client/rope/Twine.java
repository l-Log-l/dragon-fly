package dev.dragonfly.client.rope;

import java.util.Arrays;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Пролёт верёвки между двумя местами, каким его видно. Движок считает верёвку натянутой и о том, как она провисла, не знает, поэтому висит,
 * качается и ложится на землю она здесь.
 *
 * <p>Это цепочка одинаковых звеньев. Обычно длину им возвращают соседними парами, много раз по кругу, и длинная верёвка всё равно
 * тянется, как резинка. Здесь цепочка решается вся разом: каждое звено связано только с двумя соседними, а такую систему решают за один
 * проход туда и один обратно. Тик при этом поделён на мелкие шаги, чтобы и поправка в каждом была мала.
 *
 * <p>Почти натянутая верёвка ходит вся одной дугой, и ведут её одной точкой, серединой: звенья в ней только дрожали бы.
 */
final class Twine {
	/** На столько шагов поделён тик. */
	static final int STEPS = 5;
	/** Сколько раз за шаг решают цепочку и сколько раз убирают из решения звенья, которые в нём не тянут, а толкают. */
	private static final int PASSES = 2, CUTS = 3;
	/** На столько за шаг в квадрате падает всё. */
	private static final double FALL = 9.81 / 400 / (STEPS * STEPS);
	/** Какую долю скорости относительно концов верёвка теряет за тик — и когда её укладывают, а смотреть ещё некому. */
	private static final double LOSES = 0.03, SETTLES = 0.5;
	/** Натянутую качает часто, и трение прядей гасит её тем быстрее, чем чаще: такую долю скорости за тик теряет дуга глубиной в блок. */
	private static final double RUBS = 0.05;
	/** Встречный ветер: верёвка в две точки толщиной весит килограммов шесть на блок, и на двадцати блоках в секунду её относит градусов на тридцать. */
	private static final double WIND = 0.015;
	/** Насколько соседние точки за шаг выравнивают скорость: резких изломов у толстой верёвки не бывает. */
	private static final double SMOOTH = 0.02;
	/** Конец, который за тик рванулся вот настолько иначе, чем раньше, переставили, и верёвка переезжает вместе с ним. */
	private static final double LEAP = 2;
	/** При каком запасе длины, в долях, провисшая становится дугой, а дуга — провисшей. */
	private static final double TIGHTENS = 0.009, LOOSENS = 0.012;
	/** Звену, которому не хватает до натяжения этой доли, тянуть тоже, может быть, придётся. */
	private static final double NEAR = 0.05;
	/** Самая малая податливость: у цепочки, прямой, как струна, решение иначе не единственное. */
	private static final double SOFT = 1e-6;
	/** Точки через одну не ближе этой доли двух звеньев: пополам верёвка не складывается. */
	private static final double BEND = 0.6;
	/** Лежащее звено за шаг расправляется на такую долю недостачи и на такую же уходит вбок: лишняя верёвка ложится петлями. */
	private static final double LAYS = 0.1;
	/** Звено, вытянутое во столько раз, за что-то зацепилось. Движок об этом не знает, поэтому верёвку пропускают насквозь. */
	private static final double HOOKED = 1.6;
	/** Точка дуги, которую стена удержала дальше стольких блоков от её места, тоже проходит насквозь. */
	private static final double STUCK = 0.75;

	/** Обо что она стукается. */
	interface Ground {
		/**
		 * Точка за шаги тика с {@code first} по {@code last} прошла из одного места в другое. Второе записано в {@code to}, начиная с
		 * {@code at}, и если она во что-то упёрлась, станет тем, где упёрлась.
		 */
		boolean stop(double x, double y, double z, int first, double[] to, int at, int last);
	}

	/** Вокруг пусто. */
	static final Ground AIRY = (x, y, z, first, to, at, last) -> false;

	final int links;
	/** Места точек в конце прошлого тика и этого, по три числа на каждую. */
	private final double[] was, now;
	/** Сколько каждая прошла за последний шаг. */
	private final double[] pace;
	/** Лежит ли она на чём-нибудь. */
	private final boolean[] rests;
	/** Где были концы и на сколько они сдвинулись за прошлый тик. */
	private Vec3 from, to, went = Vec3.ZERO, wentTo = Vec3.ZERO;
	/** У дуги — насколько её середина отошла от прямой. {@code null} — это цепочка. */
	private @Nullable Vec3 sag;
	private Vec3 sway = Vec3.ZERO;
	/** Насколько точки ещё не дошли до дуги, которой верёвка только что стала. */
	private final double[] off;

	// черновики: начало шага, куда смотрит звено, насколько оно длинно и сама система
	private final double[] before, ways, over, upper, pull;
	private final boolean[] pulls;

	/** @param points места точек от начала к концу; их на одну больше, чем звеньев */
	Twine(double[] points) {
		links = points.length / 3 - 1;
		was = points.clone();
		now = points.clone();
		from = at(now, 0);
		to = at(now, links);
		pace = new double[points.length];
		off = new double[points.length];
		before = new double[points.length];
		rests = new boolean[links + 1];
		ways = new double[3 * links];
		over = new double[links];
		upper = new double[links];
		pull = new double[links];
		pulls = new boolean[links];
	}

	/** Прямая. */
	static Twine straight(Vec3 from, Vec3 to, int links) {
		double[] points = new double[3 * (links + 1)];
		for (int i = 0; i <= links; i++) {
			put(points, i, from.lerp(to, (double) i / links));
		}
		return new Twine(points);
	}

	/**
	 * Провисшая, какой она свисала бы под грузом, скользящим по ней, — и чуть змейкой, иначе лишняя легла бы ровной чертой.
	 *
	 * @param seed у каждой верёвки своя змейка
	 */
	static Twine loose(Vec3 from, Vec3 to, double length, int links, int seed) {
		Vec3 way = to.subtract(from);
		double wide = way.horizontalDistance(), chord = way.length();
		if (length <= chord * (1 + LOOSENS)) {
			return straight(from, to, links);
		}
		// оба колена такой верёвки уходят вниз под одним углом
		double steep = Math.sqrt(length * length - wide * wide), first = (length - way.y * length / steep) / 2;
		Vec3 flat = wide < 1e-6 ? new Vec3(1, 0, 0) : new Vec3(way.x / wide, 0, way.z / wide), side = new Vec3(-flat.z, 0, flat.x);
		Vec3 low = from.add(flat.scale(first * wide / length)).subtract(0, first * steep / length, 0);
		double[] points = new double[3 * (links + 1)];
		for (int i = 0; i <= links; i++) {
			double along = length * i / links;
			Vec3 at = along < first ? from.lerp(low, along / first) : low.lerp(to, Math.min((along - first) / Math.max(length - first, 1e-9), 1));
			put(points, i, i == 0 || i == links ? at : at.add(side.scale(0.03 * Math.sin(0.9 * i + seed))));
		}
		return new Twine(points);
	}

	private static void put(double[] all, int i, Vec3 at) {
		all[3 * i] = at.x;
		all[3 * i + 1] = at.y;
		all[3 * i + 2] = at.z;
	}

	private static Vec3 at(double[] all, int i) {
		return new Vec3(all[3 * i], all[3 * i + 1], all[3 * i + 2]);
	}

	/** Где точка в конце этого тика. */
	Vec3 now(int i) {
		return at(now, i);
	}

	/** Сколько она прошла за последний шаг. */
	Vec3 pace(int i) {
		return at(pace, i);
	}

	void pace(int i, Vec3 now) {
		put(pace, i, now);
	}

	boolean rests(int i) {
		return rests[i];
	}

	/** Натянута ли она почти до предела. */
	boolean tight() {
		return sag != null;
	}

	/** Где точку видно в эту долю тика, если концы сейчас видно вот где. {@code to} — {@code null}, если второй свободен. */
	void shown(int i, float part, Vec3 from, @Nullable Vec3 to, double[] into, int at) {
		double along = (double) i / links;
		int last = 3 * links;
		for (int k = 0; k < 3; k++) {
			double first = part(from, k) - Mth.lerp(part, was[k], now[k]), second = to == null ? first : part(to, k) - Mth.lerp(part, was[last + k], now[last + k]);
			into[at + k] = Mth.lerp(part, was[3 * i + k], now[3 * i + k]) + Mth.lerp(along, first, second);
		}
	}

	/** Сколько блоков за этот тик прошла самая быстрая из точек. */
	double speed() {
		double most = 0;
		for (int i = 0; i <= links; i++) {
			most = Math.max(most, Mth.square(now[3 * i] - was[3 * i]) + Mth.square(now[3 * i + 1] - was[3 * i + 1]) + Mth.square(now[3 * i + 2] - was[3 * i + 2]));
		}
		return Math.sqrt(most);
	}

	/** Тик прошёл, а она не шелохнулась. */
	void rest() {
		System.arraycopy(now, 0, was, 0, now.length);
		Arrays.fill(pace, 0);
		sway = went = wentTo = Vec3.ZERO;
	}

	/** Укладывает её, пока никто не смотрит. */
	void settle(Vec3 from, Vec3 to, double length, int ticks, Ground ground) {
		for (int i = 0; i < ticks; i++) {
			step(from, to, length, SETTLES, ground);
		}
		rest();
	}

	/**
	 * Новый тик.
	 *
	 * @param from   где теперь её начало
	 * @param to     где конец; {@code null} — он свободен
	 * @param length сколько её всего, блоков
	 */
	void step(Vec3 from, @Nullable Vec3 to, double length, Ground ground) {
		step(from, to, length, LOSES, ground);
	}

	private void step(Vec3 from, @Nullable Vec3 to, double length, double loses, Ground ground) {
		System.arraycopy(now, 0, was, 0, now.length);
		Vec3 goes = from.subtract(this.from), goesTo = to == null ? goes : to.subtract(this.to);
		if (goes.distanceTo(went) > LEAP || goesTo.distanceTo(wentTo) > LEAP) {
			for (int i = 0; i <= links; i++) {
				for (int k = 0; k < 3; k++) {
					double jump = Mth.lerp((double) i / links, part(goes, k), part(goesTo, k));
					was[3 * i + k] += jump;
					now[3 * i + k] += jump;
				}
			}
			this.from = from;
			goes = goesTo = Vec3.ZERO;
		}
		double chord = to == null ? 0 : from.distanceTo(to);
		if (to != null && length < chord * (1 + (sag == null ? TIGHTENS : LOOSENS))) {
			bow(from, to, goes, goesTo, chord * Math.sqrt(3 * Math.max(length / chord - 1, 0) / 8), loses, ground);
		} else {
			sag = null;
			chain(goes, goesTo, to == null ? links : links - 1, length / links, loses, ground);
		}
		this.from = from;
		this.to = to == null ? at(now, links) : to;
		went = goes;
		wentTo = goesTo;
	}

	private static double part(Vec3 of, int k) {
		return k == 0 ? of.x : k == 1 ? of.y : of.z;
	}

	// дуга

	/** @param deep дальше этого от прямой её середина отойти не может */
	private void bow(Vec3 from, Vec3 to, Vec3 goes, Vec3 goesTo, double deep, double loses, Ground ground) {
		if (sag == null) {
			Vec3 middle = links % 2 == 0 ? at(now, links / 2) : at(now, links / 2).lerp(at(now, links / 2 + 1), 0.5);
			sag = middle.subtract(this.from.lerp(this.to, 0.5));
			sway = at(pace, links / 2);
			for (int i = 0; i <= links; i++) {
				put(off, i, at(now, i).subtract(bent(this.from, this.to, i)));
			}
		}
		Vec3 along = to.subtract(from).normalize(), drift = goes.add(goesTo).scale(0.5 / STEPS);
		double keeps = 1 - Math.max(loses, Math.min(RUBS / Math.sqrt(deep), 1)) / STEPS;
		for (int step = 0; step < STEPS; step++) {
			Vec3 moves = drift.add(sway.subtract(drift).scale(keeps));
			moves = moves.scale(1 - Math.min(WIND * moves.length(), 0.5));
			Vec3 next = sag.add(moves).subtract(drift).subtract(0, FALL, 0);
			next = next.subtract(along.scale(next.dot(along)));
			next = next.scale(Math.min(1, deep / Math.max(next.length(), 1e-9)));
			sway = next.subtract(sag).add(drift);
			sag = next;
		}
		for (int i = 0; i <= links; i++) {
			Vec3 left = at(off, i).scale(0.6), goal = bent(from, to, i).add(left);
			put(off, i, left);
			put(now, i, goal);
			rests[i] = i > 0 && i < links && ground.stop(was[3 * i], was[3 * i + 1], was[3 * i + 2], 0, now, 3 * i, STEPS);
			if (rests[i] && at(now, i).distanceToSqr(goal) > STUCK * STUCK) {
				put(now, i, goal);
			}
			put(pace, i, at(now, i).subtract(at(was, i)).scale(1.0 / STEPS));
		}
	}

	private Vec3 bent(Vec3 from, Vec3 to, int i) {
		double part = (double) i / links;
		return from.lerp(to, part).add(sag.scale(4 * part * (1 - part)));
	}

	// цепочка

	/** @param free последняя из точек, которым можно двигаться */
	private void chain(Vec3 goes, Vec3 goesTo, int free, double link, double loses, Ground ground) {
		for (int step = 1; step <= STEPS; step++) {
			System.arraycopy(now, 0, before, 0, now.length);
			fall(goes, goesTo, free, loses);
			for (int k = 0; k < 3; k++) {
				now[k] = before[k] + part(goes, k) / STEPS;
				if (free < links) {
					now[3 * links + k] = before[3 * links + k] + part(goesTo, k) / STEPS;
				}
			}
			for (int pass = 0; pass < PASSES; pass++) {
				tighten(link, free);
			}
			form(link, free);
			boolean hooked = far(0) > HOOKED * link;
			for (int i = 1; i <= free; i++) {
				boolean next = i < links && far(i) > HOOKED * link;
				rests[i] = !hooked && !next && ground.stop(before[3 * i], before[3 * i + 1], before[3 * i + 2], step - 1, now, 3 * i, step);
				hooked = next;
			}
			for (int i = 0; i < now.length; i++) {
				pace[i] = now[i] - before[i];
			}
		}
	}

	/** Какой длины звено было в начале шага. */
	private double far(int i) {
		int a = 3 * i;
		return Math.sqrt(Mth.square(before[a + 3] - before[a]) + Mth.square(before[a + 4] - before[a + 1]) + Mth.square(before[a + 5] - before[a + 2]));
	}

	/** Ведёт точки туда, куда их несут скорость, ветер и тяжесть. */
	private void fall(Vec3 goes, Vec3 goesTo, int free, double loses) {
		double keeps = 1 - loses / STEPS;
		double[] back = {pace[0], pace[1], pace[2]}, moves = new double[3];
		for (int i = 1; i <= free; i++) {
			double along = (double) i / links;
			for (int k = 0; k < 3; k++) {
				int at = 3 * i + k;
				double own = pace[at], ahead = i < links ? pace[at + 3] : own, drift = Mth.lerp(along, part(goes, k), part(goesTo, k)) / STEPS;
				moves[k] = drift + (own + SMOOTH * ((back[k] + ahead) / 2 - own) - drift) * keeps;
				back[k] = own;
			}
			double wind = 1 - Math.min(WIND * Math.sqrt(moves[0] * moves[0] + moves[1] * moves[1] + moves[2] * moves[2]), 0.5);
			now[3 * i] += moves[0] * wind;
			now[3 * i + 1] += moves[1] * wind - FALL;
			now[3 * i + 2] += moves[2] * wind;
		}
	}

	/** Возвращает растянутым звеньям их длину. */
	private void tighten(double link, int free) {
		boolean taut = false;
		for (int i = 0; i < links; i++) {
			int a = 3 * i;
			double x = now[a + 3] - now[a], y = now[a + 4] - now[a + 1], z = now[a + 5] - now[a + 2], size = Math.sqrt(x * x + y * y + z * z), scale = size < 1e-9 ? 0 : 1 / size;
			ways[a] = x * scale;
			ways[a + 1] = y * scale;
			ways[a + 2] = z * scale;
			over[i] = size - link;
			pulls[i] = over[i] > -NEAR * link;
			taut |= over[i] > 0;
		}
		if (!taut) {
			return;
		}
		for (int cut = 0; !solve(free) && cut < CUTS; cut++) {
			for (int i = 0; i < links; i++) {
				pulls[i] &= pull[i] >= 0;
			}
		}
		for (int i = 1; i <= free; i++) {
			int a = 3 * i;
			double ahead = i < links ? Math.max(pull[i], 0) : 0, back = Math.max(pull[i - 1], 0);
			double x = -ways[a - 3] * back, y = -ways[a - 2] * back, z = -ways[a - 1] * back;
			if (ahead > 0) {
				x += ways[a] * ahead;
				y += ways[a + 1] * ahead;
				z += ways[a + 2] * ahead;
			}
			double scale = Math.min(1, link / 2 / Math.max(Math.sqrt(x * x + y * y + z * z), 1e-12));
			now[a] += x * scale;
			now[a + 1] += y * scale;
			now[a + 2] += z * scale;
		}
	}

	/** С какой силой тянуть каждому звену, чтобы все стали нужной длины. {@code false} — какие-то в ответе не тянут, а толкают. */
	private boolean solve(int free) {
		double beside = 0;
		for (int i = 0; i < links; i++) {
			double own = pulls[i] ? (i > 0 ? 1 : 0) + (i < free ? 1 : 0) + SOFT : 1, next = 0;
			if (pulls[i] && i + 1 < links && pulls[i + 1]) {
				int a = 3 * i;
				next = -(ways[a] * ways[a + 3] + ways[a + 1] * ways[a + 4] + ways[a + 2] * ways[a + 5]);
			}
			own -= beside * (i > 0 ? upper[i - 1] : 0);
			upper[i] = next / own;
			pull[i] = ((pulls[i] ? over[i] : 0) - beside * (i > 0 ? pull[i - 1] : 0)) / own;
			beside = next;
		}
		boolean pulling = pull[links - 1] >= 0;
		for (int i = links - 2; i >= 0; i--) {
			pull[i] -= upper[i] * pull[i + 1];
			pulling &= pull[i] >= 0;
		}
		return pulling;
	}

	/** Верёвка толстая: пополам не складывается, а лишняя ложится петлями, а не комом. */
	private void form(double link, int free) {
		for (int i = 0; i + 2 <= links; i++) {
			part(i, i + 2, 2 * BEND * link, 0.5, 0, free);
		}
		for (int i = 0; i < links; i++) {
			if (rests[i] && rests[i + 1]) {
				part(i, i + 1, link, LAYS, Math.sin(0.7 * i), free);
			}
		}
	}

	/** Раздвигает две точки, если между ними меньше, чем надо. {@code aside} — и насколько сдвигает их вбок. */
	private void part(int i, int j, double least, double share, double aside, int free) {
		int a = 3 * i, b = 3 * j;
		double x = now[b] - now[a], y = now[b + 1] - now[a + 1], z = now[b + 2] - now[a + 2], size = Math.sqrt(x * x + y * y + z * z);
		if (size >= least || size < 1e-9) {
			return;
		}
		double scale = share * (least - size) / size / 2;
		if (i > 0) {
			now[a] -= (x - z * aside) * scale;
			now[a + 1] -= y * scale;
			now[a + 2] -= (z + x * aside) * scale;
		}
		if (j <= free) {
			now[b] += (x + z * aside) * scale;
			now[b + 1] += y * scale;
			now[b + 2] += (z - x * aside) * scale;
		}
	}
}
