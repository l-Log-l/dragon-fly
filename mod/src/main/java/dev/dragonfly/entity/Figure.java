package dev.dragonfly.entity;

import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.yard.Yard;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Существо среди блоков конструкции. Коробка его в игре прямая потому, что прямо стоят блоки вокруг, — поэтому и во дворе она прямая, и
 * проход корабля впору тем же, кому и на земле, как бы корабль ни накренился.
 *
 * <p>Внизу у существа куб, и он на одном месте, как конструкцию ни поверни: серединой этого куба оно за неё и держится. Остальное тело
 * вытянуто от него вдоль той стороны конструкции, что смотрит вверх. Точно так же видит его движок.
 */
public final class Figure {
	/** Стоящий на палубе после пересчёта не должен оказаться в самой палубе, блоков. */
	static final double LIFT = 1 / 1024.0;
	/** Под ногами у него просвет, и потолок ровно по росту он задевает на такой волос: это ещё не «внутри блока». */
	static final double GRAZE = 2.5 / 1024;
	/** Голова — кубик вокруг глаз: в стену он не войдёт. Блоков от глаз до его грани. */
	private static final double HEAD = 0.1;
	/** Стороны в том порядке, в каком их называет движок. */
	private static final Direction[] SIDES = {Direction.WEST, Direction.DOWN, Direction.NORTH, Direction.EAST, Direction.UP, Direction.SOUTH};
	private static final Vec3 UP = new Vec3(0, 1, 0);

	private Figure() {
	}

	/** Какая сторона конструкции для него верх. Кому в опрокинутом корабле негде выпрямиться, тот лежит, и верх у него прежний. */
	public static Direction up(Construct construct, @Nullable Entity entity) {
		Ride ride = entity == null ? null : Ride.of(entity.getRootVehicle());
		return ride != null && ride.spine.body == construct.id ? SIDES[ride.spine.side] : up(construct);
	}

	/** Сторона конструкции, которая сейчас смотрит вверх. */
	public static Direction up(Construct construct) {
		return Direction.getApproximateNearest(construct.frame().turnIn(UP));
	}

	/** То же для движка. */
	public static int side(Construct construct, Entity entity) {
		return List.of(SIDES).indexOf(up(construct, entity));
	}

	/** На какой высоте от подошвы место, которым оно держится за конструкцию. Стрела и рамка — сами по себе точка. */
	public static double core(Entity entity) {
		return entity instanceof Projectile || entity instanceof BlockAttachedEntity ? 0 : core(entity.getBoundingBox());
	}

	private static double core(AABB box) {
		return Math.min(box.getXsize(), box.getYsize()) / 2;
	}

	/** Это место в мире: оно и ноги движутся вместе, даже когда конструкция качается. */
	static Vec3 pivot(Entity entity) {
		return entity.position().add(0, core(entity), 0);
	}

	// среди блоков двора

	/** Середина подошвы, во дворе. */
	public static Vec3 sole(Construct construct, Entity entity) {
		return sole(construct, Visit.box(entity), up(construct, entity), core(entity));
	}

	private static Vec3 sole(Construct construct, AABB world, Direction up, double core) {
		return construct.toYard((world.minX + world.maxX) / 2, world.minY + core, (world.minZ + world.maxZ) / 2).subtract(up.getUnitVec3().scale(core));
	}

	/** Где во дворе окажутся ноги того, кто пришёл туда в гости с этого места мира: верх там у всех один — верх конструкции. */
	static Vec3 visiting(Construct construct, Entity entity, Vec3 feet) {
		double core = core(entity);
		return construct.toYard(feet.add(0, core, 0)).subtract(0, core - LIFT, 0);
	}

	/** Клетка двора, в которой оно стоит, или та, что выше неё на {@code height}. */
	public static BlockPos cell(Construct construct, Entity entity, double height) {
		return BlockPos.containing(sole(construct, entity).add(up(construct, entity).getUnitVec3().scale(height + LIFT)));
	}

	/** Его коробка, во дворе. */
	public static AABB of(Construct construct, Entity entity) {
		return of(construct, Visit.box(entity), up(construct, entity));
	}

	/** Какой была бы во дворе эта коробка мира, если в ней — существо. */
	static AABB of(Construct construct, AABB world, Direction up) {
		return slice(sole(construct, world, up, core(world)), up, world.getXsize() / 2).expandTowards(up.getUnitVec3().scale(world.getYsize()));
	}

	/** Срез тела на уровне глаз, во дворе. Кого блок закрыл по этот срез, тот задыхается. Совсем плоской коробки для игры нет. */
	static AABB head(Construct construct, Entity entity, Vec3 aside) {
		Direction up = up(construct, entity);
		return slice(sole(construct, Visit.box(entity).move(aside), up, core(entity)).add(up.getUnitVec3().scale(entity.getEyeHeight())), up, entity.getBbWidth() * 0.4).inflate(5e-7);
	}

	private static AABB slice(Vec3 middle, Direction up, double half) {
		return new AABB(middle, middle).inflate(up.getStepX() == 0 ? half : 0, up.getStepY() == 0 ? half : 0, up.getStepZ() == 0 ? half : 0);
	}

	/** Дальше этого от своей коробки в мире оно не бывает ни в каких осях. */
	public static AABB room(AABB world) {
		return room(world, world);
	}

	/** То же на всём пути {@code path}: в начале его оно занимало {@code world}. */
	public static AABB room(AABB path, AABB world) {
		return path.inflate(Math.max(world.getXsize(), world.getYsize()));
	}

	/** Ноги того, чья подошва стоит на этом месте двора, — в мире. */
	public static Vec3 feet(Construct construct, Entity entity, Vec3 sole) {
		return feet(construct, core(entity), sole);
	}

	/** То же для того, кого там ещё нет: какой у него будет коробка. */
	public static Vec3 feet(Construct construct, AABB box, Vec3 sole) {
		return feet(construct, core(box), sole);
	}

	private static Vec3 feet(Construct construct, double core, Vec3 sole) {
		return construct.toWorld(sole.x, sole.y + core, sole.z).subtract(0, core, 0);
	}

	// глаза

	/**
	 * Рисуется существо отвесно, и у стены, нависшей над накренённой палубой, глаза оказались бы внутри неё. Поэтому голова идёт к своему
	 * обычному месту от середины тела и останавливается у стены, как остановилось бы само тело. На открытом месте глаза там же, где всегда.
	 *
	 * @param eye    где глазам быть, отвесно над ногами
	 * @param height на какой они высоте от подошвы
	 */
	public static Vec3 eyes(Entity entity, Vec3 eye, double height) {
		Constructs<?> constructs = Constructs.of(entity.level());
		if (constructs.isEmpty() || !(entity instanceof LivingEntity) || entity.noPhysics || Yard.contains(eye.x)) {
			return eye;
		}
		Vec3 pivot = eye.subtract(0, height - core(entity), 0);
		for (Construct construct : constructs.near(new AABB(pivot, eye).inflate(height))) {
			eye = head(construct, entity, pivot, eye);
		}
		return eye;
	}

	private static Vec3 head(Construct construct, Entity entity, Vec3 pivot, Vec3 eye) {
		Vec3 up = up(construct, entity).getUnitVec3(), body = construct.toYard(pivot), there = construct.toYard(eye);
		double along = Math.min(there.subtract(body).dot(up), entity.getBbHeight() - core(entity) - HEAD);
		Vec3 neck = body.add(up.scale(along)), way = there.subtract(neck);
		if (Math.max(Math.abs(way.x), Math.max(Math.abs(way.y), Math.abs(way.z))) + HEAD <= entity.getBbWidth() / 2) {
			// ещё внутри тела, а там стен нет
			return eye;
		}
		Vec3 went = Entity.collideBoundingBox(null, way, AABB.ofSize(neck, 2 * HEAD, 2 * HEAD, 2 * HEAD), entity.level(), List.of());
		return went.distanceToSqr(way) < 1e-12 ? eye : construct.toWorld(neck.add(went));
	}
}
