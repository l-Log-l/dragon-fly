package dev.dragonfly.client.rope;

import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.construct.Frame;
import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Обо что стукается верёвка: блоки мира и кораблей. Точка верёвки — коробочка с неё толщиной и ходит по осям, как существа у самой игры, а о
 * корабль стукается в его осях: на едущей палубе она лежит, а не ползёт.
 */
final class Bumps implements Twine.Ground {
	private static final double HALF = ClientRope.THICK / 2;
	/** Меньше этого — рядом, а не внутри. */
	private static final double EDGE = 1e-5;
	/** Трение: столько пути вбок съедает каждый блок, на который её вдавило в стену. */
	private static final double RUBS = 0.7;
	/** Из блока, поставленного прямо на верёвку, её выталкивает с такой скоростью, блоков за шаг. */
	private static final double LETS = 0.1;
	private static final double[] NONE = {};

	/** Корабль у самой верёвки: где он был в начале тика и после каждого шага. */
	private record Ship(Vec3i zero, Frame[] frames, AABB bounds) {
	}

	private final ClientLevel level;
	/** Коробки блоков, уже раздутые на половину её толщины, по шесть чисел на каждую. Живут один тик. */
	private final Long2ObjectOpenHashMap<double[]> cells = new Long2ObjectOpenHashMap<>();
	private final BlockPos.MutableBlockPos cell = new BlockPos.MutableBlockPos();
	private final List<Ship> ships = new ArrayList<>();
	/** Клетки блоков, сквозь которые она проходит: за них её привязали. */
	private long[] fast = {};
	private final double[] at = new double[3], goal = new double[3], held = new double[3];

	Bumps(ClientLevel level) {
		this.level = level;
	}

	/** Новый тик: блоки могли смениться. */
	void forget() {
		cells.clear();
	}

	/** Дальше речь пойдёт о верёвке, которая вся в этой коробке. */
	void around(AABB box, long... fast) {
		this.fast = fast;
		ships.clear();
		for (ClientConstruct ship : ClientConstructs.of(level).near(box.inflate(1))) {
			Frame[] frames = new Frame[Twine.STEPS + 1];
			for (int step = 0; step <= Twine.STEPS; step++) {
				frames[step] = ship.moving() ? ship.before().toward(ship.frame(), (double) step / Twine.STEPS, ship.center()) : ship.frame();
			}
			ships.add(new Ship(ship.zero, frames, ship.bounds().inflate(1)));
		}
	}

	@Override
	public boolean stop(double x, double y, double z, int first, double[] to, int i, int last) {
		boolean stopped = slide(x, y, z, to, i);
		for (Ship ship : ships) {
			if (!ship.bounds.contains(to[i], to[i + 1], to[i + 2])) {
				continue;
			}
			Vec3 from = ship.frames[first].in(x, y, z), here = ship.frames[last].in(to[i], to[i + 1], to[i + 2]);
			double[] yard = {here.x + ship.zero.getX(), here.y + ship.zero.getY(), here.z + ship.zero.getZ()};
			if (slide(from.x + ship.zero.getX(), from.y + ship.zero.getY(), from.z + ship.zero.getZ(), yard, 0)) {
				Vec3 out = ship.frames[last].out(yard[0] - ship.zero.getX(), yard[1] - ship.zero.getY(), yard[2] - ship.zero.getZ());
				to[i] = out.x;
				to[i + 1] = out.y;
				to[i + 2] = out.z;
				stopped = true;
			}
		}
		return stopped;
	}

	/** Ведёт точку сначала вверх или вниз, потом вбок, и останавливает у первой стены. Всё — в мире или во дворе. */
	private boolean slide(double x, double y, double z, double[] to, int i) {
		at[0] = x;
		at[1] = y;
		at[2] = z;
		if (leave()) {
			System.arraycopy(at, 0, to, i, 3);
			return true;
		}
		System.arraycopy(to, i, goal, 0, 3);
		boolean stopped = false;
		int wider = Math.abs(goal[0] - x) >= Math.abs(goal[2] - z) ? 0 : 2;
		for (int axis : new int[] {1, wider, 2 - wider}) {
			at[axis] = reach(axis, goal[axis]);
			held[axis] = Math.abs(goal[axis] - at[axis]);
			stopped |= held[axis] > 0;
		}
		if (stopped) {
			rub(x, y, z);
			System.arraycopy(at, 0, to, i, 3);
		}
		return stopped;
	}

	/** Чем сильнее её прижало к стене, тем короче её путь вдоль стены. */
	private void rub(double x, double y, double z) {
		goal[0] = x;
		goal[1] = y;
		goal[2] = z;
		for (int axis = 0; axis < 3; axis++) {
			if (held[axis] > 0) {
				int a = (axis + 1) % 3, b = (axis + 2) % 3;
				double goes = Math.hypot(at[a] - goal[a], at[b] - goal[b]), keeps = Math.max(0, 1 - RUBS * held[axis] / Math.max(goes, 1e-12));
				at[a] = goal[a] + (at[a] - goal[a]) * keeps;
				at[b] = goal[b] + (at[b] - goal[b]) * keeps;
			}
		}
	}

	/** Докуда можно дойти вдоль этой оси. */
	private double reach(int axis, double to) {
		double from = at[axis];
		if (from == to) {
			return to;
		}
		int a = (axis + 1) % 3, b = (axis + 2) % 3;
		int[] low = new int[3], high = new int[3];
		low[axis] = Mth.floor(Math.min(from, to) - HALF);
		high[axis] = Mth.floor(Math.max(from, to) + HALF);
		low[a] = Mth.floor(at[a] - HALF);
		high[a] = Mth.floor(at[a] + HALF);
		low[b] = Mth.floor(at[b] - HALF);
		high[b] = Mth.floor(at[b] + HALF);
		for (int x = low[0]; x <= high[0]; x++) {
			for (int y = low[1]; y <= high[1]; y++) {
				for (int z = low[2]; z <= high[2]; z++) {
					double[] boxes = boxes(x, y, z);
					for (int i = 0; i < boxes.length; i += 6) {
						if (at[a] <= boxes[i + a] + EDGE || at[a] >= boxes[i + 3 + a] - EDGE || at[b] <= boxes[i + b] + EDGE || at[b] >= boxes[i + 3 + b] - EDGE) {
							continue;
						}
						double near = boxes[i + axis], far = boxes[i + 3 + axis];
						if (to > from && from <= near + EDGE && to > near) {
							to = near;
						} else if (to < from && from >= far - EDGE && to < far) {
							to = far;
						}
					}
				}
			}
		}
		return to;
	}

	/** Точка внутри блока выходит наружу — туда, куда ближе и где свободно. {@code false} — она не внутри. */
	private boolean leave() {
		double[] in = inside(at[0], at[1], at[2]);
		if (in == null) {
			return false;
		}
		int out = 1;
		double least = Double.MAX_VALUE, goes = LETS;
		for (int side = 0; side < 6; side++) {
			int axis = side % 3;
			double far = side < 3 ? in[axis] - at[axis] : in[3 + axis] - at[axis];
			if (Math.abs(far) < least && inside(axis == 0 ? at[0] + far : at[0], axis == 1 ? at[1] + far : at[1], axis == 2 ? at[2] + far : at[2]) == null) {
				least = Math.abs(far);
				out = axis;
				goes = far;
			}
		}
		at[out] += Mth.clamp(goes, -LETS, LETS);
		return true;
	}

	/** Коробка, внутри которой это место; {@code null} — здесь свободно. */
	private double[] inside(double x, double y, double z) {
		for (int cellX = Mth.floor(x - HALF); cellX <= Mth.floor(x + HALF); cellX++) {
			for (int cellY = Mth.floor(y - HALF); cellY <= Mth.floor(y + HALF); cellY++) {
				for (int cellZ = Mth.floor(z - HALF); cellZ <= Mth.floor(z + HALF); cellZ++) {
					double[] boxes = boxes(cellX, cellY, cellZ);
					for (int i = 0; i < boxes.length; i += 6) {
						if (x > boxes[i] + EDGE && x < boxes[i + 3] - EDGE && y > boxes[i + 1] + EDGE && y < boxes[i + 4] - EDGE && z > boxes[i + 2] + EDGE && z < boxes[i + 5] - EDGE) {
							return Arrays.copyOfRange(boxes, i, i + 6);
						}
					}
				}
			}
		}
		return null;
	}

	private double[] boxes(int x, int y, int z) {
		long key = BlockPos.asLong(x, y, z);
		for (long one : fast) {
			if (one == key) {
				return NONE;
			}
		}
		double[] known = cells.get(key);
		if (known == null) {
			known = look(cell.set(x, y, z));
			cells.put(key, known);
		}
		return known;
	}

	/** Лежит она на том, что видно: забор для верёвки не выше, чем он нарисован. А сквозь то, во что нельзя упереться, проходит. */
	private double[] look(BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		if (state.isAir() || state.getCollisionShape(level, pos).isEmpty()) {
			return NONE;
		}
		DoubleArrayList boxes = new DoubleArrayList(6);
		state.getShape(level, pos).forAllBoxes((x1, y1, z1, x2, y2, z2) -> {
			boxes.add(pos.getX() + x1 - HALF);
			boxes.add(pos.getY() + y1 - HALF);
			boxes.add(pos.getZ() + z1 - HALF);
			boxes.add(pos.getX() + x2 + HALF);
			boxes.add(pos.getY() + y2 + HALF);
			boxes.add(pos.getZ() + z2 + HALF);
		});
		return boxes.toDoubleArray();
	}
}
