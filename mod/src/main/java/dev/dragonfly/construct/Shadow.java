package dev.dragonfly.construct;

import it.unimi.dsi.fastutil.longs.LongConsumer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * След повёрнутой коробки на карте: что под ней и далеко ли до неё. Прямая коробка вокруг длинного корабля, летящего наискось, почти пуста,
 * и по ней он держал бы загруженными втрое больше чанков.
 *
 * <p>След — выпуклый многоугольник, стороны которого — проекции рёбер коробки. Поэтому, чтобы узнать, задевает ли он квадрат, хватает
 * сравнить их вдоль сторон квадрата и поперёк каждой из этих трёх проекций.
 */
public final class Shadow {
	private static final int AXES = 5;

	private final double x, z;
	private final double[] alongX = new double[AXES], alongZ = new double[AXES];
	/** Насколько след выходит от середины вдоль каждой оси. */
	private final double[] reach = new double[AXES];

	public Shadow(Frame frame, AABB box) {
		Vec3 middle = box.getCenter();
		middle = frame.out(middle.x, middle.y, middle.z);
		x = middle.x;
		z = middle.z;
		Vec3[] halves = {
				frame.turnOut(new Vec3(box.getXsize() / 2, 0, 0)),
				frame.turnOut(new Vec3(0, box.getYsize() / 2, 0)),
				frame.turnOut(new Vec3(0, 0, box.getZsize() / 2))
		};
		axis(0, 1, 0, halves);
		axis(1, 0, 1, halves);
		for (int i = 0; i < 3; i++) {
			axis(2 + i, -halves[i].z, halves[i].x, halves);
		}
	}

	private void axis(int i, double toX, double toZ, Vec3[] halves) {
		double length = Math.hypot(toX, toZ);
		if (length < 1e-9) {
			// ребро стоит отвесно и стороны у следа не даёт
			reach[i] = Double.POSITIVE_INFINITY;
			return;
		}
		alongX[i] = toX / length;
		alongZ[i] = toZ / length;
		for (Vec3 half : halves) {
			reach[i] += Math.abs(half.x * alongX[i] + half.z * alongZ[i]);
		}
	}

	/** Далеко ли по карте до этого места, не больше настоящего: напротив угла следа чуть меньше. Над следом — отрицательное. */
	public double distance(double toX, double toZ) {
		double far = Double.NEGATIVE_INFINITY;
		for (int i = 0; i < AXES; i++) {
			far = Math.max(far, Math.abs((toX - x) * alongX[i] + (toZ - z) * alongZ[i]) - reach[i]);
		}
		return far;
	}

	/** Задевает ли он квадрат с этой серединой. */
	private boolean covers(double atX, double atZ, double half) {
		for (int i = 0; i < AXES; i++) {
			if (Math.abs((atX - x) * alongX[i] + (atZ - z) * alongZ[i]) > reach[i] + half * (Math.abs(alongX[i]) + Math.abs(alongZ[i]))) {
				return false;
			}
		}
		return true;
	}

	/** Все чанки мира, которые он задевает. */
	public void chunks(LongConsumer each) {
		int highX = Mth.floor(x + reach[0]) >> 4, highZ = Mth.floor(z + reach[1]) >> 4;
		for (int chunkX = Mth.floor(x - reach[0]) >> 4; chunkX <= highX; chunkX++) {
			for (int chunkZ = Mth.floor(z - reach[1]) >> 4; chunkZ <= highZ; chunkZ++) {
				if (covers(chunkX * 16 + 8, chunkZ * 16 + 8, 8)) {
					each.accept(ChunkPos.asLong(chunkX, chunkZ));
				}
			}
		}
	}
}
