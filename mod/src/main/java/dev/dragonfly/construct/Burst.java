package dev.dragonfly.construct;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Лучи взрыва, когда рядом корабли. Правила те же, что у игры: из середины расходится полторы тысячи лучей, в каждом блоке они слабеют и
 * ломают те, которые одолели. Но идут они сразу по миру и по двору: где в мире свободно, луч встречает блок корабля. Каждую клетку при
 * этом осматривают один раз, а не на каждом шаге каждого луча.
 */
public final class Burst {
	/** Луч идёт по три десятых блока и с каждым шагом слабеет даже в пустоте. Сила у лучей разная. */
	private static final float STEP = 0.3F, FADE = 0.22500001F, LEAST = 0.7F, SPREAD = 0.6F;
	/** Начинаются они на гранях куба из стольких точек. */
	private static final int SIDE = 16;

	/** Клетка мира или двора, какой её застал взрыв. */
	private static final class Cell {
		final BlockPos pos;
		final BlockState state;
		/** Сколько силы отнимает каждый шаг. */
		final float cost;
		/** Клетка мира: стоит ли в ней то, во что корабль не войдёт. Клетка двора: есть ли в ней что встретить. */
		final boolean full;
		/** Клетка мира: есть ли в ней жидкость. Клетка двора: внутри ли она корпуса, где моря нет и гасить взрыв нечему. */
		final boolean other;
		boolean broken;

		Cell(BlockPos pos, BlockState state, float cost, boolean full, boolean other) {
			this.pos = pos;
			this.state = state;
			this.cost = cost;
			this.full = full;
			this.other = other;
		}
	}

	/** Выше потолка мира, ниже его дна и за краем: игра там луч обрывает. */
	private static final Cell BEYOND = new Cell(BlockPos.ZERO, Blocks.VOID_AIR.defaultBlockState(), 0, false, false);

	/** Корабль рядом и путь луча, каким он виден с корабля. */
	private final class Way {
		final Construct ship;
		final AABB space;
		final Vec3 from;
		Vec3 step = Vec3.ZERO;
		/** На каких шагах луч внутри него; первый больше последнего — мимо. */
		int first, last;
		private long asked = Long.MIN_VALUE;
		private Cell answer = BEYOND;

		Way(Construct ship) {
			this.ship = ship;
			// над верхними блоками загорается огонь
			space = ship.box().inflate(1);
			from = ship.frame().in(center.x, center.y, center.z);
		}

		void aim(Vec3 way, int most) {
			step = ship.frame().turnIn(way);
			double[] within = Sight.within(space, from, from.add(step.scale(most)));
			first = within == null ? 1 : Mth.floor(within[0] * most);
			last = within == null ? 0 : Mth.ceil(within[1] * most);
		}

		/** Что встретит луч на этом шаге; {@code null} — здесь корабля нет. */
		@Nullable Cell at(int count, boolean sea) {
			if (count < first || count > last) {
				return null;
			}
			int x = ship.zero.getX() + Mth.floor(from.x + step.x * count), y = ship.zero.getY() + Mth.floor(from.y + step.y * count), z = ship.zero.getZ() + Mth.floor(from.z + step.z * count);
			long key = BlockPos.asLong(x, y, z);
			if (key != asked) {
				asked = key;
				answer = cells.get(key);
				if (answer == null) {
					answer = look(new BlockPos(x, y, z));
					cells.put(key, answer);
				}
			}
			return answer.full || sea && answer.other ? answer : null;
		}

		private Cell look(BlockPos pos) {
			BlockState state = level.getBlockState(pos);
			FluidState fluid = level.getFluidState(pos);
			boolean hold = ship.room(pos) != Rooms.OUT;
			boolean full = !state.isAir() || hold && !fluid.isEmpty() || fire && level.getBlockState(pos.below()).isSolidRender();
			return new Cell(pos, state, cost(pos, state, fluid), full, hold);
		}
	}

	private final ServerExplosion explosion;
	private final ServerLevel level;
	private final Vec3 center;
	private final boolean fire;
	private final ExplosionDamageCalculator rules;
	private final Way[] ways;
	private final Long2ObjectOpenHashMap<Cell> cells = new Long2ObjectOpenHashMap<>();
	private final List<BlockPos> broken = new ObjectArrayList<>();
	private long asked = Long.MIN_VALUE;
	private Cell answer = BEYOND;

	private Burst(ServerExplosion explosion, ServerLevel level, boolean fire, ExplosionDamageCalculator rules, List<? extends Construct> near) {
		this.explosion = explosion;
		this.level = level;
		this.fire = fire;
		this.rules = rules;
		center = explosion.center();
		ways = near.stream().map(Way::new).toArray(Way[]::new);
	}

	/** Клетки мира и двора, которые этот взрыв сломает. {@code null} — кораблей рядом нет, и это дело самой игры. */
	public static @Nullable List<BlockPos> broken(ServerExplosion explosion, ServerLevel level, boolean fire, ExplosionDamageCalculator rules) {
		// дальше этого не дойдёт и самый сильный луч: каждый шаг отнимает у него своё и в пустоте
		double reach = explosion.radius() * (LEAST + SPREAD) / FADE * STEP + 1;
		Vec3 center = explosion.center();
		List<? extends Construct> near = Constructs.of(level).near(new AABB(center, center).inflate(reach));
		if (near.isEmpty()) {
			return null;
		}
		Burst burst = new Burst(explosion, level, fire, rules, near);
		burst.cast();
		return burst.broken;
	}

	private void cast() {
		for (int x = 0; x < SIDE; x++) {
			for (int y = 0; y < SIDE; y++) {
				boolean face = x == 0 || x == SIDE - 1 || y == 0 || y == SIDE - 1;
				for (int z = 0; z < SIDE; z += face ? 1 : SIDE - 1) {
					double wayX = side(x), wayY = side(y), wayZ = side(z), length = Math.sqrt(wayX * wayX + wayY * wayY + wayZ * wayZ);
					float power = explosion.radius() * (LEAST + level.random.nextFloat() * SPREAD);
					ray(new Vec3(wayX / length * STEP, wayY / length * STEP, wayZ / length * STEP), power);
				}
			}
		}
	}

	private static double side(int count) {
		return count / 15.0F * 2.0F - 1.0F;
	}

	private void ray(Vec3 step, float power) {
		int most = (int) (power / FADE) + 1, end = -1;
		for (Way way : ways) {
			way.aim(step, most);
			end = Math.max(end, way.last);
		}
		double x = center.x, y = center.y, z = center.z;
		for (int count = 0; power > 0; count++, power -= FADE) {
			Cell cell = at(Mth.floor(x), Mth.floor(y), Mth.floor(z));
			boolean sea = cell.other;
			for (int i = 0; i < ways.length && !cell.full; i++) {
				Cell aboard = ways[i].at(count, sea);
				if (aboard != null) {
					cell = aboard;
					break;
				}
			}
			if (cell != BEYOND) {
				power -= cell.cost;
				if (power > 0 && !cell.broken && rules.shouldBlockExplode(explosion, level, cell.pos, cell.state, power)) {
					cell.broken = true;
					broken.add(cell.pos);
				}
			} else if (count >= end) {
				return;
			}
			x += step.x;
			y += step.y;
			z += step.z;
		}
	}

	private Cell at(int x, int y, int z) {
		if (level.isOutsideBuildHeight(y) || outside(x) || outside(z)) {
			return BEYOND;
		}
		long key = BlockPos.asLong(x, y, z);
		if (key != asked) {
			asked = key;
			answer = cells.get(key);
			if (answer == null) {
				BlockPos pos = new BlockPos(x, y, z);
				BlockState state = level.getBlockState(pos);
				FluidState fluid = level.getFluidState(pos);
				answer = new Cell(pos, state, cost(pos, state, fluid), state.blocksMotion(), !fluid.isEmpty());
				cells.put(key, answer);
			}
		}
		return answer;
	}

	private static boolean outside(int at) {
		return at < -Level.MAX_LEVEL_SIZE || at >= Level.MAX_LEVEL_SIZE;
	}

	private float cost(BlockPos pos, BlockState state, FluidState fluid) {
		Optional<Float> resistance = rules.getBlockExplosionResistance(explosion, level, pos, state, fluid);
		return resistance.isPresent() ? (resistance.get() + 0.3F) * 0.3F : 0;
	}
}
