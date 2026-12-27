package dev.dragonfly.construct;

import dev.dragonfly.entity.Figure;
import java.util.function.ObjIntConsumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Пожар не знает, где кончается берег и начинается корабль. Игра разносит огонь по соседним клеткам, а у берега и у борта клетки разные.
 * Здесь тот же огонь ищет себе пищу у всех, кто рядом: на корабле, на берегу, на соседнем корабле. И не знает, где у корабля верх: огонь
 * и искры летят вверх в мире, а не по осям того, кто перевернулся.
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
	 * Чем огонь может заняться в чужих клетках, а на перевёрнутом корабле — и в своих: игра ищет пищу над ним, а верх там теперь внизу.
	 *
	 * @param burns   клетка, где может сгореть блок, и одна попытка из скольких
	 * @param ignites клетка, где может вспыхнуть новый огонь, и одна попытка из скольких
	 */
	public static void leap(Level level, BlockPos fire, ObjIntConsumer<BlockPos> burns, ObjIntConsumer<BlockPos> ignites) {
		Construct home = Constructs.at(level, fire);
		if (home != null && Figure.up(home) != Direction.UP) {
			catches(level, home, home.toWorld(Vec3.atCenterOf(fire)), 2, ignites);
		}
		others(level, fire, UP + 1, (other, at) -> {
			for (Direction side : Direction.values()) {
				BlockPos next = cell(other, at.relative(side, 1));
				if (level.isLoaded(next)) {
					burns.accept(next, side.getAxis() == Direction.Axis.Y ? ALONG : ASIDE);
				}
			}
			catches(level, other, at, -1, ignites);
		});
	}

	/** Что загорится вокруг огня, начиная с этой высоты над ним. */
	private static void catches(Level level, @Nullable Construct whose, Vec3 fire, int from, ObjIntConsumer<BlockPos> ignites) {
		for (int x = -1; x <= 1; x++) {
			for (int z = -1; z <= 1; z++) {
				for (int y = from; y <= UP; y++) {
					BlockPos next = cell(whose, fire.add(x, y, z));
					if (level.isLoaded(next)) {
						ignites.accept(next, 100 * Math.max(y, 1));
					}
				}
			}
		}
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

	/** Искра от лавы, которую везёт корабль, — в причал и в соседние корабли. */
	public static void beside(ServerLevel level, BlockPos lava, FluidState state, RandomSource random) {
		others(level, lava, LAVA, (other, at) -> {
			if (other != null) {
				spark(level, other, at, random);
			} else if (level.isLoaded(BlockPos.containing(at))) {
				state.randomTick(level, BlockPos.containing(at), random);
			}
		});
	}

	/**
	 * Искра от лавы в корабль, по правилам самой игры, но вверх она летит в мире: корабль мог лечь на борт или перевернуться.
	 *
	 * @param lava середина клетки лавы, в мире
	 */
	static void spark(ServerLevel level, Construct ship, Vec3 lava, RandomSource random) {
		if (!level.canSpreadFireAround(cell(ship, lava))) {
			return;
		}
		int jumps = random.nextInt(3);
		Vec3 at = lava;
		for (int i = 0; i < jumps; i++) {
			at = at.add(random.nextInt(3) - 1, 1, random.nextInt(3) - 1);
			BlockPos cell = cell(ship, at);
			if (!level.isLoaded(cell) || level.getBlockState(cell).blocksMotion()) {
				return;
			}
			if (level.isEmptyBlock(cell) && kindles(level, cell) && free(level, cell)) {
				level.setBlockAndUpdate(cell, BaseFireBlock.getState(level, cell));
				return;
			}
		}
		for (int i = 0; jumps == 0 && i < 3; i++) {
			BlockPos wood = cell(ship, lava.add(random.nextInt(3) - 1, 0, random.nextInt(3) - 1)), above = wood.relative(Figure.up(ship));
			if (level.isLoaded(wood) && level.isLoaded(above) && level.getBlockState(wood).ignitedByLava() && level.isEmptyBlock(above) && free(level, above)) {
				level.setBlockAndUpdate(above, BaseFireBlock.getState(level, above));
			}
		}
	}

	/** Есть ли рядом то, что загорается от лавы. */
	private static boolean kindles(Level level, BlockPos cell) {
		for (Direction side : Direction.values()) {
			BlockPos next = cell.relative(side);
			if (level.isLoaded(next) && level.getBlockState(next).ignitedByLava()) {
				return true;
			}
		}
		return false;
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
