package dev.dragonfly.construct;

import dev.dragonfly.yard.Yard;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipBlockStateContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/**
 * Луч среди блоков мира и блоков конструкций: что он встретит раньше. В осях конструкции повёрнутый корабль — обычные блоки, поэтому
 * туда переводится сам луч, а ищет по нему игра. Встреча с конструкцией — блок двора и точка мира.
 */
public final class Sight {
	/** Луч только среди блоков, стоящих на своих настоящих местах: в мире или во дворе. */
	public static final class Plain extends ClipContext {
		/** Мир, по которому идёт луч; {@code null} — он идёт по двору. */
		private final @Nullable Level world;

		private Plain(ClipContext ray, Vec3 from, Vec3 to, @Nullable Level world) {
			super(from, to, ray.block, ray.fluid, ray.collisionContext);
			this.world = world;
		}

		@Override
		public VoxelShape getFluidShape(FluidState fluid, BlockGetter level, BlockPos pos) {
			return seen(super.getFluidShape(fluid, level, pos), pos);
		}

		@Override
		public VoxelShape getBlockShape(BlockState state, BlockGetter level, BlockPos pos) {
			VoxelShape shape = super.getBlockShape(state, level, pos);
			return world == null || shape.isEmpty() || !state.getCollisionShape(level, pos).isEmpty() ? shape : seen(shape, pos);
		}

		/** В трюме нет ни моря, ни водорослей, что в нём растут: взгляд проходит там, где они стоят, как сквозь воздух. */
		private VoxelShape seen(VoxelShape shape, BlockPos pos) {
			BlockHitResult hit = world == null || shape.isEmpty() ? null : shape.clip(getFrom(), getTo(), pos);
			return hit != null && Depths.hull(world, hit.getLocation().x, hit.getLocation().y, hit.getLocation().z) != null ? Shapes.empty() : shape;
		}
	}

	/** Прямая только среди блоков, стоящих на своих настоящих местах. */
	public static final class Line extends ClipBlockStateContext {
		private Line(Vec3 from, Vec3 to, Predicate<BlockState> wanted) {
			super(from, to, wanted);
		}
	}

	private Sight() {
	}

	/** Есть ли на прямой такой блок — в мире или на любом корабле. {@code null} — конструкций рядом нет, ответит сама игра. */
	public static @Nullable BlockHitResult among(Level level, ClipBlockStateContext line) {
		if (Constructs.of(level).isEmpty()) {
			return null;
		}
		Vec3 from = Constructs.toWorld(level, line.getFrom()), to = Constructs.toWorld(level, line.getTo());
		List<? extends Construct> near = Constructs.of(level).near(new AABB(from, to));
		if (near.isEmpty() && !Yard.apart(line.getFrom().x, line.getFrom().z, line.getTo().x, line.getTo().z)) {
			return null;
		}
		boolean found = !Yard.contains(from.x) && !Yard.contains(to.x) && level.isBlockInLine(new Line(from, to, line.isTargetBlock())).getType() != HitResult.Type.MISS;
		for (Construct construct : near) {
			found = found || level.isBlockInLine(new Line(construct.toYard(from), construct.toYard(to), line.isTargetBlock())).getType() != HitResult.Type.MISS;
		}
		Vec3 way = line.getFrom().subtract(line.getTo());
		Direction side = Direction.getApproximateNearest(way.x, way.y, way.z);
		BlockPos end = BlockPos.containing(line.getTo());
		return found ? new BlockHitResult(line.getTo(), side, end, false) : BlockHitResult.miss(line.getTo(), side, end);
	}

	/** {@code null} — конструкций на пути нет, ответит сама игра. */
	public static @Nullable BlockHitResult clip(Level level, ClipContext ray) {
		Vec3 from = ray.getFrom(), to = ray.getTo();
		Construct home = Constructs.at(level, from.x, from.z), aim = Constructs.at(level, to.x, to.z);
		boolean nowhere = home == null && Yard.contains(from.x);
		if (nowhere != (aim == null && Yard.contains(to.x))) {
			// один конец там, где конструкции уже нет: между ними тридцать миллионов блоков, и смотреть там не на что
			return miss(ray);
		}
		Constructs<?> constructs = Constructs.of(level);
		if (constructs.isEmpty() || nowhere) {
			return null;
		}
		if (home != null) {
			// луч начат во дворе: сначала блоки своей конструкции, дальше — всё, что вокруг неё
			Vec3 zero = Vec3.atLowerCornerOf(home.zero), end = aim == home ? to : home.toYard(aim == null ? to : aim.toWorld(to));
			BlockHitResult own = meet(level, home, ray, from.subtract(zero), end.subtract(zero));
			if (own != null) {
				return own;
			}
			from = home.toWorld(from);
			to = home.toWorld(end);
		} else if (aim != null) {
			to = aim.toWorld(to);
		}
		List<? extends Construct> near = constructs.near(new AABB(from, to));
		if (near.isEmpty() && home == null && aim == null) {
			return null;
		}
		BlockHitResult found = level.clip(new Plain(ray, from, to, level));
		double part = found.getType() == HitResult.Type.MISS ? 1 : part(from, to, found.getLocation());
		boolean flies = flies(ray);
		for (Construct construct : near) {
			if (construct == home) {
				continue;
			}
			// снаряд летел, пока двигалась и она: его путь отсчитан от неё самой, иначе быстрый борт прошёл бы сквозь стрелу
			Vec3 start = start(construct, from, flies);
			Vec3 end = start.lerp(construct.frame().in(to.x, to.y, to.z), part);
			BlockHitResult hit = meet(level, construct, ray, start, end);
			if (hit != null) {
				Vec3 at = hit.getLocation();
				part *= part(start, end, at.subtract(Vec3.atLowerCornerOf(construct.zero)));
				found = new BlockHitResult(construct.toWorld(at), hit.getDirection(), hit.getBlockPos(), hit.isInside());
			}
		}
		return found.getType() == HitResult.Type.MISS && (home != null || aim != null) ? miss(ray) : found;
	}

	private static Vec3 start(Construct construct, Vec3 from, boolean flies) {
		return (flies ? construct.before() : construct.frame()).in(from.x, from.y, from.z);
	}

	/** Конструкции, чьи рамки и картины может встретить луч из мира. */
	public static List<? extends Construct> among(Level level, Vec3 from, AABB space) {
		return Yard.contains(from.x) ? List.of() : Constructs.of(level).near(space);
	}

	/** Начало луча во дворе: глаза — там, где они сейчас, а снаряд — там, где он был, пока корабль не сдвинулся. */
	public static Vec3 from(Construct construct, Entity who, Vec3 from) {
		return start(construct, from, who instanceof Projectile && from.equals(who.position())).add(Vec3.atLowerCornerOf(construct.zero));
	}

	private static BlockHitResult miss(ClipContext ray) {
		Vec3 way = ray.getFrom().subtract(ray.getTo());
		return BlockHitResult.miss(ray.getTo(), Direction.getApproximateNearest(way.x, way.y, way.z), BlockPos.containing(ray.getTo()));
	}

	/** Какую долю пути луч прошёл до точки. */
	private static double part(Vec3 from, Vec3 to, Vec3 at) {
		double whole = to.distanceToSqr(from);
		return whole == 0 ? 0 : Math.min(Math.sqrt(at.distanceToSqr(from) / whole), 1);
	}

	/** Не ход ли это снаряда за тик. */
	private static boolean flies(ClipContext ray) {
		return ray.collisionContext instanceof EntityCollisionContext who && who.getEntity() instanceof Projectile projectile && ray.getFrom().equals(projectile.position());
	}

	/** Встреча с блоками одной конструкции: концы луча — от её нуля, ответ — во дворе. */
	private static @Nullable BlockHitResult meet(Level level, Construct construct, ClipContext ray, Vec3 from, Vec3 to) {
		// вдали от её блоков двор пуст и не загружен
		double[] within = within(construct.box().inflate(1), from, to);
		if (within == null) {
			return null;
		}
		Vec3 zero = Vec3.atLowerCornerOf(construct.zero);
		Vec3 start = (within[0] == 0 ? from : from.lerp(to, within[0])).add(zero), end = (within[1] == 1 ? to : from.lerp(to, within[1])).add(zero);
		BlockHitResult hit = level.clip(new Plain(ray, start, end, null));
		if (hit.getType() == HitResult.Type.MISS) {
			hit = null;
		}
		return construct.rooms().wet() && ray.fluid != ClipContext.Fluid.NONE ? dip(construct, ray, start, hit == null ? end : hit.getLocation(), hit) : hit;
	}

	/** С какой доли пути по какую он идёт внутри коробки; {@code null} — мимо. */
	public static double @Nullable [] within(AABB box, Vec3 from, Vec3 to) {
		double enter = 0, exit = 1;
		for (Direction.Axis axis : Direction.Axis.VALUES) {
			double at = from.get(axis), way = to.get(axis) - at;
			if (Math.abs(way) < 1e-12) {
				if (at < box.min(axis) || at > box.max(axis)) {
					return null;
				}
				continue;
			}
			double low = (box.min(axis) - at) / way, high = (box.max(axis) - at) / way;
			enter = Math.max(enter, Math.min(low, high));
			exit = Math.min(exit, Math.max(low, high));
		}
		return enter < exit ? new double[]{enter, exit} : null;
	}

	/** Встреча с водой в отсеках: блоков у неё нет, поэтому клетки на пути просматриваются по одной. {@code beyond} — что будет, если воды там нет. */
	private static @Nullable BlockHitResult dip(Construct construct, ClipContext ray, Vec3 from, Vec3 to, @Nullable BlockHitResult beyond) {
		double high = construct.toWorld(from).y, fall = construct.toWorld(to).y - high;
		return BlockGetter.traverseBlocks(from, to, beyond, (none, pos) -> {
			Rooms.Fill fill = construct.rooms().fill(construct.room(pos));
			double[] within = fill == null || !ray.fluid.canPick(fill.fluid().defaultFluidState()) ? null : within(new AABB(pos), from, to);
			if (within == null) {
				return null;
			}
			double surface = construct.surface(fill), at = within[0];
			if (!Depths.reaches(construct, surface, pos)) {
				// вода едва зашла в эту клетку: вся она в той, что ниже
				return null;
			}
			if (high + fall * at >= surface - (fall < 0 ? Depths.SHALLOW : 0)) {
				// в клетку луч входит над водой: до поверхности он в ней ещё может дойти
				at = fall < 0 ? Math.max((surface - high) / fall, 0) : 1;
				if (at >= within[1]) {
					return null;
				}
				Vec3 up = construct.frame().turnIn(new Vec3(0, 1, 0));
				return new BlockHitResult(from.lerp(to, at), Direction.getApproximateNearest(up.x, up.y, up.z), pos.immutable(), false);
			}
			Vec3 back = from.subtract(to);
			return new BlockHitResult(from.lerp(to, at), Direction.getApproximateNearest(back.x, back.y, back.z), pos.immutable(), at == 0);
		}, none -> none);
	}

	/** Попадание в блок двора — с точкой во дворе: от неё игра отсчитывает, в какую часть блока попали. */
	public static BlockHitResult inYard(Level level, BlockHitResult hit) {
		Construct construct = Constructs.at(level, hit.getBlockPos());
		Vec3 at = hit.getLocation();
		if (construct == null || Constructs.at(level, at.x, at.z) != null || hit.getType() == HitResult.Type.MISS) {
			return hit;
		}
		return new BlockHitResult(construct.toYard(at), hit.getDirection(), hit.getBlockPos(), hit.isInside(), hit.isWorldBorderHit());
	}
}
