package dev.dragonfly.construct;

import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.HashCommon;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Местность, по которой игра ищет путь, если рядом корабли: с палубы виден пирс, а с пирса — палуба. */
public final class Shore extends PathNavigationRegion implements AutoCloseable {
	/**
	 * Что в уже осмотренных клетках. Поиск спрашивает об одной и той же десятки раз, а чужие блоки каждый раз искать заново — считать
	 * повороты. Память одна на измерение: поиски идут по очереди.
	 */
	static final class Memory {
		private static final int SIZE = 1 << 13;

		private final long[] cells = new long[SIZE];
		private final BlockState[] states = new BlockState[SIZE];
		private final @Nullable PathType[] types = new PathType[SIZE];
		/** Блок в клетке — чужой: берега, моря или соседнего корабля. */
		private final boolean[] alien = new boolean[SIZE];
		/** В каком поиске клетка осмотрена. */
		private final int[] searches = new int[SIZE];
		private int search;
		private boolean busy;

		private void begin() {
			busy = true;
			if (++search == 0) {
				Arrays.fill(searches, 0);
				search = 1;
			}
		}
	}

	private final Grid grid;
	private final Memory memory;
	/** Идти надо по своей палубе: берег и море — только преграда. */
	private final boolean aboard;

	private Shore(Level level, BlockPos from, Grid grid, boolean aboard) {
		super(level, from, from);
		this.grid = grid;
		this.aboard = aboard;
		memory = Constructs.of(level).memory();
		memory.begin();
	}

	/**
	 * Местность вокруг моба.
	 *
	 * @param deck чья под ним палуба; {@code null} — он на земле, и клетки вокруг — мира
	 * @param aboard тот, кому надо на другой конец своей палубы, за борт ради этого не прыгает
	 * @param low  нижний угол, в этих же клетках
	 * @return {@code null} — кораблей рядом нет, и хватит обычной
	 */
	public static @Nullable Shore open(Level level, @Nullable Construct deck, boolean aboard, BlockPos low, BlockPos high) {
		Constructs<?> constructs = Constructs.of(level);
		if (constructs.isEmpty()) {
			return null;
		}
		AABB area = AABB.encapsulatingFullBlocks(low, high);
		if (deck != null) {
			area = deck.toWorld(area);
		} else if (!constructs.touches(area)) {
			return null;
		}
		return new Shore(level, low, Grid.of(level, deck, area), aboard);
	}

	/** Поиск окончен. */
	@Override
	public void close() {
		memory.busy = false;
	}

	static Memory memory(@Nullable Memory last) {
		return last == null || last.busy ? new Memory() : last;
	}

	private int look(int x, int y, int z) {
		long cell = BlockPos.asLong(x, y, z);
		int slot = (int) HashCommon.mix(cell) & Memory.SIZE - 1;
		if (memory.searches[slot] != memory.search || memory.cells[slot] != cell) {
			memory.searches[slot] = memory.search;
			memory.cells[slot] = cell;
			memory.states[slot] = grid.at(x, y, z);
			memory.alien[slot] = grid.alien();
			memory.types[slot] = null;
		}
		return slot;
	}

	@Override
	public BlockState getBlockState(BlockPos pos) {
		return memory.states[look(pos.getX(), pos.getY(), pos.getZ())];
	}

	@Override
	public FluidState getFluidState(BlockPos pos) {
		return getBlockState(pos).getFluidState();
	}

	@Override
	public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
		return level.getBlockEntity(grid.source(pos.getX(), pos.getY(), pos.getZ()));
	}

	@Override
	public BlockGetter getChunkForCollisions(int chunkX, int chunkZ) {
		return this;
	}

	/** Чем эта клетка кажется идущему. */
	public PathType type(BlockPos pos) {
		int slot = look(pos.getX(), pos.getY(), pos.getZ());
		PathType type = memory.types[slot];
		if (type == null) {
			type = memory.types[slot] = WalkNodeEvaluator.getPathTypeFromState(this, pos);
		}
		return type;
	}

	/** За бортом ли эта клетка для того, кому туда нельзя: чужой блок в ней самой или под ней. */
	public boolean overboard(int x, int y, int z) {
		if (!aboard) {
			return false;
		}
		int slot = look(x, y, z);
		return memory.alien[slot] || memory.states[slot].isAir() && memory.alien[look(x, y - 1, z)];
	}

	/** Высота пола в этой клетке; {@code plain} — что решила игра. */
	public double floor(BlockPos pos, double plain) {
		return grid.floor(pos.getX(), pos.getY(), pos.getZ(), plain);
	}

	/** То же для одной клетки, когда поиск давно окончен. */
	public static double floor(Level level, Vec3 at, double plain) {
		if (!Yard.contains(at.x) && Constructs.of(level).over(at.x, at.z).isEmpty()) {
			return plain;
		}
		BlockPos cell = BlockPos.containing(at);
		return Grid.around(level, cell).floor(cell.getX(), cell.getY(), cell.getZ(), plain);
	}

	/**
	 * Куда встанет тот, кого отправили в эту клетку: из пустоты он спустится на то, что под ней, — на землю или на палубу, — а из блока
	 * поднимется на его крышу.
	 *
	 * @return {@code null} — кораблей в этом столбце нет, и решит сама игра
	 */
	public static @Nullable BlockPos surface(Level level, BlockPos pos) {
		Construct deck = Constructs.at(level, pos);
		Vec3 at = Vec3.atCenterOf(pos);
		if (deck != null) {
			BlockPos.MutableBlockPos down = pos.mutable();
			int bottom = deck.zero.getY() + Mth.floor(deck.box().minY);
			while (down.getY() >= bottom && level.getBlockState(down).isAir()) {
				down.move(Direction.DOWN);
			}
			if (down.getY() >= bottom) {
				return out(level, down.getY() == pos.getY() ? down : down.move(Direction.UP));
			}
			// палубы под ней нет: дальше — отвесно вниз
			at = deck.toWorld(at);
		} else if (Yard.contains(pos) || Constructs.of(level).over(at.x, at.z).isEmpty()) {
			return null;
		}
		BlockPos.MutableBlockPos down = BlockPos.containing(at).mutable();
		if (!level.getBlockState(down).isAir()) {
			return out(level, down);
		}
		while (down.getY() >= level.getMinY() && level.getBlockState(down).isAir()) {
			down.move(Direction.DOWN);
		}
		double top = down.getY() + 1;
		BlockPos ground = down.getY() < level.getMinY() ? pos : down.above(), found = null;
		for (Construct ship : Constructs.of(level).over(at.x, at.z)) {
			Ray plumb = Ray.plumb(ship, at.x, at.z);
			if (plumb.find(at.y, top, Ray.ANY)) {
				top = plumb.at();
				found = plumb.stuck() ? plumb.yard() : plumb.before();
			}
		}
		return found == null ? ground : out(level, found.mutable());
	}

	/** Вверх, пока клетка занята. */
	private static BlockPos out(Level level, BlockPos.MutableBlockPos pos) {
		while (pos.getY() <= level.getMaxY() && level.getBlockState(pos).isSolid()) {
			pos.move(Direction.UP);
		}
		return pos.immutable();
	}
}
