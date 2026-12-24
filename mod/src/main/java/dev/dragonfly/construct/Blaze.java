package dev.dragonfly.construct;

import java.util.function.Consumer;
import java.util.function.ObjIntConsumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Пожар не знает, где кончается берег и начинается корабль. Игра разносит огонь по соседним клеткам, а у берега и у борта клетки разные.
 * Здесь тот же огонь ищет себе пищу у всех, кто рядом: на корабле, на берегу, на соседнем корабле.
 */
public final class Blaze {
	/** Вверх огонь перескакивает на столько блоков, а вниз и в стороны — на один. */
	private static final int UP = 4;
	/** Так далеко от себя поджигает лава. */
	private static final int LAVA = 3;
	/** Соседа огонь сжигает реже, чем раз из стольких, а того, кто под ним или над ним, — чуть чаще. */
	private static final int ASIDE = 300, ALONG = 250;

	private Blaze() {
	}

	/**
	 * Чем огонь может заняться в чужих клетках.
	 *
	 * @param burns   клетка, где может сгореть блок, и одна попытка из скольких
	 * @param ignites клетка, где может вспыхнуть новый огонь, и одна попытка из скольких
	 */
	public static void leap(Level level, BlockPos fire, ObjIntConsumer<BlockPos> burns, ObjIntConsumer<BlockPos> ignites) {
		others(level, fire, UP + 1, (other, at) -> {
			for (Direction side : Direction.values()) {
				BlockPos next = cell(other, at.relative(side, 1));
				if (level.isLoaded(next)) {
					burns.accept(next, side.getAxis() == Direction.Axis.Y ? ALONG : ASIDE);
				}
			}
			for (int x = -1; x <= 1; x++) {
				for (int z = -1; z <= 1; z++) {
					for (int y = -1; y <= UP; y++) {
						BlockPos next = cell(other, at.add(x, y, z));
						if (level.isLoaded(next)) {
							ignites.accept(next, 100 * Math.max(y, 1));
						}
					}
				}
			}
		});
	}

	/** Есть ли вплотную к огню чужой блок, который горит: у костра на берегу стоит деревянный борт. */
	public static boolean fed(Level level, BlockPos fire, Predicate<BlockState> burns) {
		boolean[] fed = {false};
		others(level, fire, 1, (other, at) -> {
			for (Direction side : Direction.values()) {
				BlockPos next = cell(other, at.relative(side, 1));
				fed[0] = fed[0] || level.isLoaded(next) && burns.test(level.getBlockState(next));
			}
		});
		return fed[0];
	}

	/** Те же места, что у этой лавы, но в клетках остальных. */
	public static void beside(Level level, BlockPos lava, Consumer<BlockPos> then) {
		others(level, lava, LAVA, (other, at) -> {
			BlockPos cell = cell(other, at);
			if (level.isLoaded(cell)) {
				then.accept(cell);
			}
		});
	}

	private interface Neighbour {
		/** @param other кто рядом; {@code null} — мир */
		void at(@Nullable Construct other, Vec3 at);
	}

	private static void others(Level level, BlockPos pos, double reach, Neighbour then) {
		Constructs<?> constructs = Constructs.of(level);
		if (constructs.isEmpty()) {
			return;
		}
		Construct home = Constructs.at(level, pos);
		Vec3 at = Constructs.toWorld(level, Vec3.atCenterOf(pos));
		if (home != null) {
			then.at(null, at);
		}
		for (Construct construct : constructs.near(AABB.ofSize(at, reach * 2, reach * 2, reach * 2))) {
			if (construct != home) {
				then.at(construct, at);
			}
		}
	}

	private static BlockPos cell(@Nullable Construct construct, Vec3 at) {
		return BlockPos.containing(construct == null ? at : construct.toYard(at));
	}

	/** Свободна ли эта клетка на самом деле: на том же месте мира может стоять борт или причал, а может быть и море. */
	public static boolean free(Level level, BlockPos pos) {
		if (Constructs.of(level).isEmpty()) {
			return true;
		}
		if (!level.getFluidState(pos).isEmpty()) {
			return false;
		}
		boolean[] free = {true};
		others(level, pos, 0, (other, at) -> {
			BlockPos cell = cell(other, at);
			free[0] = free[0] && level.isLoaded(cell) && !level.getBlockState(cell).blocksMotion();
		});
		return free[0];
	}
}
