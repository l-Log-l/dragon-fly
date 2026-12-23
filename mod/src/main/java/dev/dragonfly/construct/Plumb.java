package dev.dragonfly.construct;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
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
 * Отвес: вертикаль мира сквозь блоки одной конструкции. Корабль накренён, а дождь и солнце всё равно падают прямо вниз.
 *
 * <p>Место на нём — высота мира. Клетки проходятся по одной, ни одна не пропускается.
 */
final class Plumb {
	/** Остановит ли отвес этот блок. */
	interface Stop {
		boolean at(BlockState state, Plumb plumb);
	}

	/** Что останавливает дождь и снег в мире, то и здесь. */
	static final Stop RAIN = (state, plumb) -> Heightmap.Types.MOTION_BLOCKING.isOpaque().test(state);
	/** Солнце светит сквозь стекло и открытый люк, но не сквозь листву и плиту. */
	static final Stop SUN = (state, plumb) -> state.getLightBlock() > 0 || state.canOcclude() && state.useShapeForLightOcclusion() && plumb.meets(state.getOcclusionShape());
	static final Stop ANY = (state, plumb) -> true;

	private static final BlockState AIR = Blocks.AIR.defaultBlockState();
	private static final Direction.Axis[] AXES = Direction.Axis.VALUES;
	private static final Vec3 UP = new Vec3(0, 1, 0);
	/** Наклон меньше этого — всё равно что никакого. */
	private static final double FLAT = 1e-9;

	private final Construct ship;
	/** Куда она ведёт вверх в осях конструкции и где проходит на нулевой высоте мира. */
	private final double[] way, base;

	private final int[] cell = new int[3];
	private BlockState state = AIR;
	/** Высоты, на которых она вошла в эту клетку и вышла бы из неё. */
	private double enter, leave;
	/** Поперёк какой оси грань, сквозь которую она вошла; −1 — началась прямо здесь. */
	private int side;
	private boolean down;

	private int sectionX, sectionY = Integer.MIN_VALUE, sectionZ;
	private @Nullable LevelChunkSection section;

	Plumb(Construct ship, double x, double z) {
		this.ship = ship;
		Vec3 up = ship.frame().turnIn(UP), zero = ship.frame().in(x, 0, z);
		way = new double[] {up.x, up.y, up.z};
		base = new double[] {zero.x, zero.y, zero.z};
	}

	/** Идёт с одной высоты на другую до первого блока, который её остановит. {@code false} — такого нет. */
	boolean find(double from, double to, Stop stop) {
		AABB box = ship.box();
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
			// на самой грани клетка — та, куда ведёт отвес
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
		int x = ship.zero.getX() + cell[0], y = ship.zero.getY() + cell[1], z = ship.zero.getZ() + cell[2];
		if (sectionX != x >> 4 || sectionY != y >> 4 || sectionZ != z >> 4) {
			sectionX = x >> 4;
			sectionY = y >> 4;
			sectionZ = z >> 4;
			LevelChunk chunk = ship.chunk(sectionX, sectionZ);
			int index = ship.level().getSectionIndexFromSectionY(sectionY);
			section = chunk == null || index < 0 || index >= chunk.getSectionsCount() || chunk.getSection(index).hasOnlyAir() ? null : chunk.getSection(index);
		}
		return section == null ? AIR : section.getBlockState(x & 15, y & 15, z & 15);
	}

	/** Задевает ли она в этой клетке такую форму. */
	boolean meets(VoxelShape shape) {
		return shape.clip(yard(enter), yard(leave), yard()) != null;
	}

	/** На какой высоте она касается такой формы в этой клетке; если проходит мимо — где из клетки выходит. */
	double touch(VoxelShape shape) {
		var hit = shape.clip(yard(enter), yard(leave), yard());
		return hit == null ? leave : hit.isInside() ? enter : ship.toWorld(hit.getLocation()).y;
	}

	/** Точка двора на этой высоте. */
	private Vec3 yard(double height) {
		return new Vec3(ship.zero.getX() + base[0] + way[0] * height, ship.zero.getY() + base[1] + way[1] * height, ship.zero.getZ() + base[2] + way[2] * height);
	}

	/** Блок, на котором она остановилась. */
	BlockState state() {
		return state;
	}

	/** Его клетка двора. */
	BlockPos yard() {
		return ship.zero.offset(cell[0], cell[1], cell[2]);
	}

	/** На какой высоте она в неё вошла. */
	double height() {
		return enter;
	}

	/** Остановилась ли, не выходя из клетки, с которой начала. */
	boolean stuck() {
		return side < 0;
	}

	/** Клетка двора перед гранью, сквозь которую она вошла в эту. */
	BlockPos before() {
		return yard().relative(side < 0 ? Direction.UP
				: Direction.fromAxisAndDirection(AXES[side], way[side] > 0 == down ? Direction.AxisDirection.POSITIVE : Direction.AxisDirection.NEGATIVE));
	}
}
