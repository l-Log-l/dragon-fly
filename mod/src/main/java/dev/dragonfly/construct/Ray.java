package dev.dragonfly.construct;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/**
 * Луч: прямая мира сквозь блоки одной конструкции или самого мира. Клетки проходятся по одной, ни одна не пропускается, а место на луче —
 * сколько до него от начала. Чаще всего это отвес: корабль накренён, а дождь и солнце всё равно падают прямо вниз.
 */
final class Ray {
	/** Остановит ли луч этот блок. */
	interface Stop {
		boolean at(BlockState state, Ray ray);
	}

	/** Что останавливает дождь и снег в мире, то и здесь. */
	static final Stop RAIN = (state, ray) -> Heightmap.Types.MOTION_BLOCKING.isOpaque().test(state);
	/** Солнце светит сквозь стекло и открытый люк, но не сквозь листву и плиту. */
	static final Stop SUN = (state, ray) -> state.getLightBlock() > 0 || state.canOcclude() && state.useShapeForLightOcclusion() && ray.meets(state.getOcclusionShape());
	/** Всё, обо что можно удариться. */
	static final Stop WALL = (state, ray) -> state.blocksMotion()
			&& (state.isCollisionShapeFullBlock(ray.level, ray.yard()) || ray.meets(state.getCollisionShape(ray.level, ray.yard())));
	static final Stop ANY = (state, ray) -> true;

	private static final BlockState AIR = Blocks.AIR.defaultBlockState();
	private static final Direction.Axis[] AXES = Direction.Axis.VALUES;
	private static final Vec3 UP = new Vec3(0, 1, 0);
	/** Наклон меньше этого — всё равно что никакого. */
	private static final double FLAT = 1e-9;
	/** Весь мир без двора. */
	private static final double WORLD = Level.MAX_LEVEL_SIZE;

	private final Level level;
	/** Сквозь чьи блоки он идёт; {@code null} — мира. */
	private final @Nullable Construct ship;
	private final BlockPos zero;
	private final AABB box;
	/** Куда он ведёт в осях этих блоков и где начинается. */
	private final double[] way, base;

	private final int[] cell = new int[3];
	private BlockState state = AIR;
	/** Где он вошёл в эту клетку и где вышел бы из неё. */
	private double enter, leave;
	/** Поперёк какой оси грань, сквозь которую он вошёл; −1 — начался прямо здесь. */
	private int side;
	private boolean down;

	private int sectionX, sectionY = Integer.MIN_VALUE, sectionZ;
	private @Nullable LevelChunkSection section;

	private Ray(Level level, @Nullable Construct ship, Vec3 from, Vec3 way) {
		this.level = level;
		this.ship = ship;
		zero = ship == null ? BlockPos.ZERO : ship.zero;
		box = ship == null ? new AABB(-WORLD, level.getMinY(), -WORLD, WORLD, level.getMaxY() + 1, WORLD) : ship.box();
		Vec3 along = ship == null ? way : ship.frame().turnIn(way), start = ship == null ? from : ship.frame().in(from.x, from.y, from.z);
		this.way = new double[] {along.x, along.y, along.z};
		base = new double[] {start.x, start.y, start.z};
	}

	/** Отвес: идёт вверх, и место на нём — высота мира. */
	static Ray plumb(Construct ship, double x, double z) {
		return new Ray(ship.level(), ship, new Vec3(x, 0, z), UP);
	}

	/**
	 * Из точки мира в эту сторону.
	 *
	 * @param ship сквозь чьи блоки; {@code null} — сквозь блоки мира
	 * @param way  единичной длины
	 */
	static Ray of(Level level, @Nullable Construct ship, Vec3 from, Vec3 way) {
		return new Ray(level, ship, from, way);
	}

	/** Идёт от одного места до другого, хоть и назад, до первого блока, который его остановит. {@code false} — такого нет. */
	boolean find(double from, double to, Stop stop) {
		down = to < from;
		double low = Math.min(from, to), high = Math.max(from, to);
		side = -1;
		for (int i = 0; i < 3; i++) {
			double min = box.min(AXES[i]), max = box.max(AXES[i]);
			if (Math.abs(way[i]) < FLAT) {
				if (base[i] < min || base[i] >= max) {
					return false;
				}
				continue;
			}
			double bottom = ((way[i] > 0 ? min : max) - base[i]) / way[i], top = ((way[i] > 0 ? max : min) - base[i]) / way[i];
			if (bottom > low) {
				low = bottom;
				side = down ? side : i;
			}
			if (top < high) {
				high = top;
				side = down ? i : side;
			}
		}
		if (low >= high) {
			return false;
		}

		double start = down ? high : low, length = high - low, done = 0;
		double[] next = new double[3];
		for (int i = 0; i < 3; i++) {
			double along = down ? -way[i] : way[i], here = base[i] + way[i] * start;
			boolean flat = Math.abs(along) < FLAT;
			// на самой грани клетка — та, куда он ведёт
			int into = along < 0 && !flat ? Mth.ceil(here) - 1 : Mth.floor(here);
			cell[i] = Math.clamp(into, (int) box.min(AXES[i]), (int) box.max(AXES[i]) - 1);
			next[i] = flat ? Double.MAX_VALUE : Math.max(((along > 0 ? cell[i] + 1 : cell[i]) - here) / along, 0);
		}
		while (true) {
			int out = next[0] < next[1] ? next[0] < next[2] ? 0 : 2 : next[1] < next[2] ? 1 : 2;
			double end = Math.min(next[out], length);
			enter = down ? start - done : start + done;
			leave = down ? start - end : start + end;
			state = read();
			if (!state.isAir() && stop.at(state, this)) {
				return true;
			}
			boolean plus = way[out] > 0 != down;
			cell[out] += plus ? 1 : -1;
			if (end >= length || cell[out] < box.min(AXES[out]) || cell[out] >= box.max(AXES[out])) {
				return false;
			}
			done = end;
			next[out] += 1 / Math.abs(way[out]);
			side = out;
		}
	}

	private BlockState read() {
		int x = zero.getX() + cell[0], y = zero.getY() + cell[1], z = zero.getZ() + cell[2];
		if (sectionX != x >> 4 || sectionY != y >> 4 || sectionZ != z >> 4) {
			sectionX = x >> 4;
			sectionY = y >> 4;
			sectionZ = z >> 4;
			LevelChunk chunk = ship == null ? level.getChunkSource().getChunkNow(sectionX, sectionZ) : ship.chunk(sectionX, sectionZ);
			int index = level.getSectionIndexFromSectionY(sectionY);
			section = chunk == null || index < 0 || index >= chunk.getSectionsCount() || chunk.getSection(index).hasOnlyAir() ? null : chunk.getSection(index);
		}
		return section == null ? AIR : section.getBlockState(x & 15, y & 15, z & 15);
	}

	/** Задевает ли он в этой клетке такую форму. */
	boolean meets(VoxelShape shape) {
		return shape.clip(yard(enter), yard(leave), yard()) != null;
	}

	/** Где он касается такой формы в этой клетке; если проходит мимо — где из клетки выходит. */
	double touch(VoxelShape shape) {
		var hit = shape.clip(yard(enter), yard(leave), yard());
		if (hit == null || hit.isInside()) {
			return hit == null ? leave : enter;
		}
		Vec3 from = hit.getLocation().subtract(yard(0));
		return from.x * way[0] + from.y * way[1] + from.z * way[2];
	}

	/** Точка луча среди блоков. */
	private Vec3 yard(double at) {
		return new Vec3(zero.getX() + base[0] + way[0] * at, zero.getY() + base[1] + way[1] * at, zero.getZ() + base[2] + way[2] * at);
	}

	/** Блок, на котором он остановился. */
	BlockState state() {
		return state;
	}

	/** Клетка этого блока: двора, а у мира — мира. */
	BlockPos yard() {
		return zero.offset(cell[0], cell[1], cell[2]);
	}

	/** Где он в неё вошёл. */
	double at() {
		return enter;
	}

	/** Остановился ли, не выходя из клетки, с которой начал. */
	boolean stuck() {
		return side < 0;
	}

	/** Клетка перед гранью, сквозь которую он вошёл в эту. */
	BlockPos before() {
		return yard().relative(side < 0 ? Direction.UP
				: Direction.fromAxisAndDirection(AXES[side], way[side] > 0 == down ? Direction.AxisDirection.POSITIVE : Direction.AxisDirection.NEGATIVE));
	}
}
