package dev.dragonfly.client.rubble;

import dev.dragonfly.client.ClientConstruct;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Край упавшего: здесь из-под него вырывается воздух, а с ним и пыль.
 *
 * <p>Деться воздуху некуда, кроме щели между упавшим и землёй, поэтому пылит не место удара, а весь край. Если упавшее проломило землю, щель —
 * вдоль его боков, и пыль бьёт из неё вверх. А если ушло в неё с головой, остаётся только колодец над ним.
 *
 * @param middle где ударилось
 * @param radius далеко ли до края, в среднем
 * @param step   далеко ли от одного места до другого
 */
record Rim(Vec3 middle, Vec3 up, List<Spot> spots, double radius, double step) {
	/** По стольким направлениям меряют край, чтобы расставить места по нему поровну. */
	private static final int LOOKS = 120;
	/** Столько блоков края приходится на одно место, а самих мест — не меньше и не больше. */
	private static final double EACH = 2.5;
	private static final int FEWEST = 14, MOST = 56;
	/** Если под упавшим осталось больше стольких блоков, с этой стороны оно ещё в воздухе. */
	private static final double CLOSE = 1.4;
	/** Проломив столько, оно уже не стелет пыль по земле, а выбрасывает вверх. */
	private static final double DEEP = 2.5;
	/** Чем упавшее было, уже не узнать: землю ищут не выше стольких блоков. */
	private static final double UNKNOWN = 6;
	/** По такому камню мерили, сколько нужно пыли: край у него в стольких блоках от середины. */
	private static final double USUAL = 2.3;

	/**
	 * Место у края.
	 *
	 * @param out куда отсюда наружу
	 * @param jet 0 — пыль стелется по земле, 1 — бьёт вверх
	 * @param own что здесь лежит
	 */
	record Spot(Vec3 at, Vec3 out, float jet, Crumb own) {
	}

	/**
	 * @param ship   что упало, если оно ещё цело
	 * @param size   а если нет — половина его ширины
	 * @param detail чем дальше оно от глаз, тем меньше мест хватит, от 0 до 1
	 */
	static Rim of(Walls walls, @Nullable ClientConstruct ship, Vec3 at, Vec3 up, double size, double detail, Crumb ground, RandomSource random) {
		Vec3 side = (Math.abs(up.y) < 0.9 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0)).cross(up).normalize(), ahead = up.cross(side);
		Outline outline = ship == null ? null : new Outline(ship.frame(), ship.box(), up);
		Vec3[] ways = new Vec3[LOOKS + 1];
		double[] reach = new double[LOOKS + 1], along = new double[LOOKS + 1];
		for (int i = 0; i <= LOOKS; i++) {
			double angle = Mth.TWO_PI * (i % LOOKS) / LOOKS;
			ways[i] = side.scale(Math.cos(angle)).add(ahead.scale(Math.sin(angle)));
			reach[i] = outline == null ? size : outline.reach(at, ways[i]);
			along[i] = i == 0 ? 0 : along[i - 1] + ways[i].scale(reach[i]).distanceTo(ways[i - 1].scale(reach[i - 1]));
		}
		int count = Math.max((int) (Mth.clamp(along[LOOKS] / EACH, FEWEST, MOST) * detail), 8);
		double tall = outline == null ? UNKNOWN : outline.top(at), most = Double.isNaN(tall) ? UNKNOWN : tall + 3, high = 0, radius = 0;
		List<Spot> spots = new ArrayList<>(count);
		for (int i = 0, look = 1; i < count; i++) {
			double want = along[LOOKS] * (i + random.nextDouble()) / count;
			while (look < LOOKS && along[look] < want) {
				look++;
			}
			double part = Mth.clamp((want - along[look - 1]) / Math.max(along[look] - along[look - 1], 1e-9), 0, 1);
			Vec3 edge = ways[look - 1].scale(reach[look - 1]).lerp(ways[look].scale(reach[look]), part);
			double far = edge.length();
			Vec3 way = far < 1e-6 ? ways[look] : edge.scale(1 / far), out = outline == null ? way : way.scale(0.4).add(outline.side(at.add(edge)).scale(0.6)).normalize();
			double step = Math.max(0.5, far / 8);
			for (double now = far; now >= 0; now -= step) {
				double found = walls.surface(at.add(way.scale(now + 0.6)), up, high, most);
				if (found == Walls.CLOSED) {
					Spot well = now == far && outline != null ? well(walls, outline, at.add(way.scale(Math.max(far - 0.7, 0))), up, out, ground) : null;
					if (well != null) {
						spots.add(well);
						radius += far;
					}
					break;
				}
				// край склона может висеть высоко над ним: тогда воздух вырывается ближе к середине, там, где упавшее до него достало
				if (found == Walls.OPEN || ship != null && !close(walls, ship, at.add(way.scale(now - 0.2)).add(up.scale(found)), up)) {
					high = found == Walls.OPEN ? high : found;
					continue;
				}
				high = found;
				float jet = (float) Mth.clamp((high - 0.5) / DEEP, 0, 1);
				Vec3 on = at.add(way.scale(now + Mth.lerp(jet, Mth.nextDouble(random, 0.4, 1.1), 0.35))).add(up.scale(high));
				spots.add(new Spot(on, now == far ? out : way, jet, walls.under(on, up, ground)));
				radius += now;
				break;
			}
		}
		return new Rim(at, up, spots, spots.isEmpty() ? 0 : radius / spots.size(), along[LOOKS] / count);
	}

	/** Лежит ли упавшее у самой земли в этом месте. */
	private static boolean close(Walls walls, ClientConstruct ship, Vec3 ground, Vec3 up) {
		Vec3 low = ground.add(up.scale(0.3)), high = ground.add(up.scale(CLOSE));
		return walls.within(ship, low.x, low.y, low.z) || walls.within(ship, high.x, high.y, high.z);
	}

	/** Место у верхнего края упавшего, если оно ушло в породу с головой. */
	private static @Nullable Spot well(Walls walls, Outline outline, Vec3 within, Vec3 up, Vec3 out, Crumb ground) {
		double top = outline.top(within), over = Double.isNaN(top) ? Walls.CLOSED : walls.surface(within, up, top, top + 3);
		return Double.isInfinite(over) ? null : new Spot(within.add(up.scale(over)), out, 1, ground);
	}

	/** Во сколько раз клубы у этого края крупнее обычных. Размером с дом они уже не бывают. */
	double grand() {
		return Mth.clamp(Math.sqrt(radius / USUAL), 0.8, 2.6);
	}

	/** А во сколько раз их больше: у того, что шире, и край длиннее. */
	double more() {
		return Math.max(radius / USUAL / grand(), 0.8);
	}

	/** Место, ближайшее к этому, — из нескольких наугад. */
	@Nullable Spot near(Vec3 at, RandomSource random) {
		Spot best = null;
		for (int i = 0; i < 3 && !spots.isEmpty(); i++) {
			Spot one = spots.get(random.nextInt(spots.size()));
			best = best == null || one.at.distanceToSqr(at) < best.at.distanceToSqr(at) ? one : best;
		}
		return best;
	}

	/** Куда вырывается отсюда то, что летит с такой скоростью. {@code steep} — на сколько круче, чем стелется пыль. */
	Vec3 way(Spot from, double fast, double steep) {
		return from.out.scale(fast * (1 - 0.8 * from.jet)).add(up.scale(fast * (steep + 0.8 * from.jet)));
	}
}
