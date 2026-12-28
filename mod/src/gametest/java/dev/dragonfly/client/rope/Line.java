package dev.dragonfly.client.rope;

import dev.dragonfly.client.rope.ClientRope.Curve;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * Верёвка, какой её видно сейчас.
 *
 * @param points её точки по порядку
 * @param links  сколько в ней звеньев
 * @param still  уснула ли она
 */
public record Line(int thread, List<Vec3> points, double length, int links, boolean still) {
	public static List<Line> all(float part) {
		List<Line> lines = new ArrayList<>();
		for (ClientRope rope : ClientRopes.get().all()) {
			rope.show(part);
			lines.add(new Line(rope.told().thread(), points(rope.curve), rope.length(), rope.curve.size, rope.still()));
		}
		return lines;
	}

	/** Та, чей конец завязан в этом блоке: у игрока они в порядке прихода вестей. */
	public static Line from(BlockPos cell) {
		return all(1).stream().filter(line -> line.points.getFirst().distanceTo(Vec3.atCenterOf(cell)) < 1).findFirst().orElseThrow();
	}

	/** Обрывки, которые ещё не растаяли. */
	public static List<List<Vec3>> whips(float part) {
		List<List<Vec3>> lines = new ArrayList<>();
		for (Whip whip : ClientRopes.get().whips()) {
			whip.show(part);
			lines.add(points(whip.curve));
		}
		return lines;
	}

	private static List<Vec3> points(Curve curve) {
		List<Vec3> points = new ArrayList<>();
		for (int i = 0; i < curve.size; i++) {
			points.add(curve.at(i));
		}
		return points;
	}

	/** Насколько далеко от неё это место. */
	public double away(Vec3 at) {
		double least = Double.MAX_VALUE;
		for (int i = 1; i < points.size(); i++) {
			Vec3 from = points.get(i - 1), way = points.get(i).subtract(from);
			double part = way.lengthSqr() < 1e-12 ? 0 : Math.clamp(at.subtract(from).dot(way) / way.lengthSqr(), 0, 1);
			least = Math.min(least, from.add(way.scale(part)).distanceTo(at));
		}
		return least;
	}

	public double lowest() {
		return points.stream().mapToDouble(Vec3::y).min().orElseThrow();
	}
}
