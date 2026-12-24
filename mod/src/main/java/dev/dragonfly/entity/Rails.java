package dev.dragonfly.entity;

import com.mojang.datafixers.util.Pair;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.yard.Yard;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.OldMinecartBehavior;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Вагонетка на рельсах корабля. Водит её сама игра: на время хода вагонетка гостит во дворе, и рельсы, повороты, ускорители и датчики
 * для неё там — обычные блоки. Между ходами она едет вместе с палубой, как приклеенная.
 *
 * <p>Здесь то, чего обычные рельсы не знают: крен и рывки корабля, стык его рельсов с рельсами причала или другого корабля и мир
 * за бортом, который может оказаться у вагонетки на пути.
 */
public final class Rails {
	/** Тяжесть у конструкций, блоков за тик². */
	private static final double GRAVITY = 9.81 / 400;
	/** Тяжесть у вагонетки: на склоне в 45° игра разгоняет её вдоль земли вдвое слабее, на 1/128. В воде — впятеро. */
	private static final double PULL = 1 / 64.0, WET = 0.2;
	/** Какую долю веса съедает качение: от лёгкой качки груз по палубе не ползёт. */
	private static final double DRAG = 0.05;
	/** Насколько рельсы на стыке могут разойтись вдоль пути, подняться и опуститься, блоков. */
	private static final double GAP = 0.75, RISE = 0.3, DROP = 0.6;
	/** За столько блоков вагонетка видит, что рельсы причала кончаются у корабля, и каким шагом она смотрит вперёд. */
	private static final double AHEAD = 1.25, STRIDE = 0.25;
	/** Медленнее этого она никуда не едет, блоков за тик. */
	private static final double STILL = 1e-3;
	private static final Vec3 UP = new Vec3(0, 1, 0);

	private Rails() {
	}

	/** Ход вагонетки. {@code way} — как её ведёт игра. */
	public static void tick(AbstractMinecart cart, Runnable way) {
		Constructs<?> constructs = Constructs.of(cart.level());
		Walking walking = constructs.walking();
		boolean ours = walking != null && !constructs.isEmpty() && !cart.level().isClientSide() && !cart.isPassenger() && !Yard.contains(cart.getX())
				&& cart.getBehavior() instanceof OldMinecartBehavior;
		Construct ship = ours ? find(cart, constructs, walking) : null;
		if (ship == null) {
			way.run();
			return;
		}
		Ride ride = Ride.now(cart);
		Vec3 was = cart.position(), at = Figure.pivot(cart), now = ship.speedNow(at), jerk = now.subtract(ride.deck);
		ride.deck = now;
		ride.drift = ship.speed(at);
		try (Visit visit = Visit.stand(cart, ship)) {
			roll(cart, ship.frame(), jerk);
			way.run();
		}
		if (!ride.leads && !cart.isRemoved() && ride.host == ship.id && walking.bumps(cart, ship, was, cart.position())) {
			// во дворе путь свободен, а в мире там стена
			cart.setPos(was);
			cart.setDeltaMovement(Vec3.ZERO);
		}
	}

	/** Где во дворе нарисовать вагонетку, которую видно на этом месте мира; {@code null} — она не на рельсах корабля. */
	public static @Nullable Vec3 shown(AbstractMinecart cart, Vec3 at) {
		Construct ship = Ride.host(cart);
		Vec3 feet = ship == null || !holds(ship) ? null : Figure.visiting(ship, cart, at);
		return feet != null && under(cart.level(), feet) ? feet : null;
	}

	/** По рельсам какого корабля ей ехать в этом тике; {@code null} — по рельсам мира или ни по каким. */
	private static @Nullable Construct find(AbstractMinecart cart, Constructs<?> constructs, Walking walking) {
		Level level = cart.level();
		Ride ride = Ride.of(cart);
		Construct last = ride == null || !ride.railed ? null : constructs.get(ride.host);
		Vec3 at = cart.position();
		if (ride != null) {
			ride.leads = false;
		}
		if (last == null ? under(level, at) : holds(last) && under(level, Figure.visiting(last, cart, at))) {
			if (last == null) {
				walking.rail(cart, null);
			}
			if (leads(cart, last, constructs)) {
				Ride.now(cart).leads = true;
			}
			return last;
		}
		// свои рельсы кончились: чужие могут быть прямо здесь или сразу за стыком
		Vec3 way = cart.isOnRails() ? way(cart, last) : null;
		List<? extends Construct> near = constructs.near(cart.getBoundingBox().inflate(GAP + RISE));
		for (double far = 0; far <= (way == null ? 0 : GAP); far += STRIDE) {
			Vec3 there = way == null ? at : at.add(way.scale(far)), feet = last == null ? null : onto(level, there);
			if (feet != null) {
				cart.setPos(feet);
				walking.rail(cart, null);
				return null;
			}
			for (Construct ship : near) {
				feet = ship == last || !holds(ship) ? null : onto(level, place(ship, cart, there));
				if (feet != null) {
					cart.setPos(Figure.feet(ship, cart, feet));
					walking.rail(cart, ship);
					return ship;
				}
			}
		}
		if (ride != null) {
			ride.railed = false;
		}
		return null;
	}

	/** Держат ли рельсы: круче вагонетка с них сваливается. */
	private static boolean holds(Construct ship) {
		return Figure.up(ship) == Direction.UP;
	}

	/** Есть ли под колёсами рельс — там, где его ищет сама игра. */
	private static boolean under(Level level, Vec3 feet) {
		BlockPos cell = BlockPos.containing(feet);
		return BaseRailBlock.isRail(level.getBlockState(cell.below())) || BaseRailBlock.isRail(level.getBlockState(cell));
	}

	/** Куда встанут колёса, если рельс здесь или чуть выше и ниже; {@code null} — его нет. */
	private static @Nullable Vec3 onto(Level level, Vec3 feet) {
		BlockPos cell = BlockPos.containing(feet.x, feet.y + RISE, feet.z);
		for (int i = 0; i < 2; i++, cell = cell.below()) {
			BlockState state = level.getBlockState(cell);
			if (BaseRailBlock.isRail(state) && feet.y - cell.getY() < (slope(state) == 0 ? DROP : 1 + DROP)) {
				return new Vec3(feet.x, Math.max(feet.y, cell.getY() + 1 / 16.0), feet.z);
			}
		}
		return null;
	}

	/**
	 * Кончаются ли её рельсы у чужих: тогда край палубы или причала для неё — стык, а не стена.
	 *
	 * @param last по чьим рельсам она едет; {@code null} — по рельсам мира
	 */
	private static boolean leads(AbstractMinecart cart, @Nullable Construct last, Constructs<?> constructs) {
		Vec3 way = way(cart, last), at = cart.position();
		List<? extends Construct> near = way == null ? List.of() : constructs.near(cart.getBoundingBox().inflate(AHEAD + GAP));
		if (near.isEmpty()) {
			return false;
		}
		Level level = cart.level();
		double end = STRIDE;
		while (end <= AHEAD && under(level, place(last, cart, at.add(way.scale(end))))) {
			end += STRIDE;
		}
		for (double far = end; end <= AHEAD && far <= end + GAP; far += STRIDE) {
			Vec3 there = at.add(way.scale(far));
			if (last != null && onto(level, there) != null) {
				return true;
			}
			for (Construct ship : near) {
				if (ship != last && holds(ship) && onto(level, place(ship, cart, there)) != null) {
					return true;
				}
			}
		}
		return false;
	}

	/** То же место мира, но среди блоков этого корабля. */
	private static Vec3 place(@Nullable Construct ship, AbstractMinecart cart, Vec3 at) {
		return ship == null ? at : Figure.visiting(ship, cart, at);
	}

	/** Куда она едет — вдоль палубы или вдоль земли; {@code null} — стоит. */
	private static @Nullable Vec3 way(AbstractMinecart cart, @Nullable Construct last) {
		Vec3 way = cart.getDeltaMovement();
		way = last == null ? way.horizontal() : last.frame().turnOut(last.frame().turnIn(way).horizontal());
		double speed = way.length();
		return speed < STILL ? null : way.scale(1 / speed);
	}

	private static double slope(BlockState rail) {
		Pair<Vec3i, Vec3i> exits = exits(rail);
		return exits.getSecond().getY() - exits.getFirst().getY();
	}

	private static Pair<Vec3i, Vec3i> exits(BlockState rail) {
		return AbstractMinecart.exits(rail.getValue(((BaseRailBlock) rail.getBlock()).getShapeProperty()));
	}

	/**
	 * Накренившаяся или дёрнувшаяся палуба катит вагонетку туда, куда её тянет кажущаяся тяжесть: настоящая вместе с той, что вдавливает
	 * пассажира в кресло. Уклон самих рельсов игра считает сама, здесь — только то, что к нему добавил корабль.
	 *
	 * @param jerk насколько за тик сменилась скорость палубы
	 */
	private static void roll(AbstractMinecart cart, Frame frame, Vec3 jerk) {
		BlockState rail = cart.level().getBlockState(cart.getCurrentBlockPosOrRailBelow());
		if (!BaseRailBlock.isRail(rail)) {
			return;
		}
		Pair<Vec3i, Vec3i> exits = exits(rail);
		Vec3 way = new Vec3(exits.getSecond().getX() - exits.getFirst().getX(), 0, exits.getSecond().getZ() - exits.getFirst().getZ()).normalize();
		double slope = slope(rail), pull = PULL * (cart.isInWater() ? WET : 1) / (1 + slope * slope);
		Vec3 up = frame.turnIn(UP.add(jerk.scale(1 / GRAVITY)));
		double along = -pull * (up.dot(way) + (up.y - 1) * slope);
		if (Math.abs(along) > pull * DRAG) {
			cart.setDeltaMovement(cart.getDeltaMovement().add(way.scale(along - Math.copySign(pull * DRAG, along))));
		}
	}
}
