package dev.dragonfly.entity;

import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Depths;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.engine.protocol.Footing;
import dev.dragonfly.engine.protocol.Spine;
import dev.dragonfly.yard.Yard;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InterpolationHandler;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.vehicle.minecart.MinecartFurnace;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Как существо связано с конструкциями: на чём стоит, с кем едет и куда его несёт. Есть только у тех, кто хоть раз их коснулся.
 *
 * <p>Скорость существа в игре отсчитывается от опоры: стоящий на летящем корабле для игры стоит. Вместе с кораблём его
 * переставляют раз в тик, со всей предысторией, поэтому игра этого движения не видит: ноги не перебирают, падение не копится.
 */
public final class Ride {
	/** Есть у каждого существа. */
	public interface Holder {
		@Nullable Ride dragonfly$ride();

		void dragonfly$ride(Ride ride);
	}

	/** Опора под ногами, какой её помнит движок. */
	final Footing footing = new Footing();
	/** Вдоль какой стороны какой конструкции оно вытянуто, см. {@link Figure}. */
	final Spine spine = new Spine();
	/** Конструкция, с которой оно живёт: стоит на ней, держится за неё или только что подпрыгнуло. 0 — с миром. */
	long host;
	/** Стоит не на самой конструкции, а на том, кто на ней едет: на лодке, на шалкере, на лопастях её мельницы. */
	boolean perched;
	/** Который был перенос, когда оно в последний раз стояло на её движущейся части, см. {@link Walking#perch}. */
	int rested = -2;
	/** Сервер назвал его конструкцию, а само оно ещё не ходило: стоит ли оно на ней, неизвестно, и пока его возят, как приклеенное. */
	boolean unsure;
	/** Вагонетка на рельсах своей конструкции: ведёт её сама игра, а палуба возит, как приклеенную. */
	boolean railed;
	/** Её рельсы вот-вот продолжатся чужими — причала или корабля: край той палубы ей в этом тике не стена, см. {@link Rails}. */
	boolean leads;
	/** Конструкция, в чьей воде оно было на своём последнем ходу: в залитом трюме, в бассейне на палубе. 0 — ни в чьей. */
	long bath;
	/** От чьей воды отсчитана его скорость. */
	private long afloat;
	/** Куда его несёт, блоков за тик сервера: стоящего — опора, а в воздухе — разгон, с которым оно от неё оторвалось. */
	Vec3 drift = Vec3.ZERO;
	/** Чем перенос за этот тик отличился от движения самой конструкции: кадры между тиками это сглаживают. */
	private Vec3 slip = Vec3.ZERO;
	/** Конструкция, о которой сервер сказал игрокам: от неё отсчитаны места существа в пакетах. */
	long told;
	/** На сколько его сдвинул последний перенос, блоков за тик сервера, и который это был перенос. */
	private Vec3 shove = Vec3.ZERO;
	private int shoved;
	/** Как быстро в последний раз двигалась палуба под ногами, блоков за тик. */
	Vec3 deck = Vec3.ZERO;
	/** Палуба сменила скорость, а ноги ещё не погасили разницу: с такой скоростью существо движется относительно неё. */
	Vec3 lag = Vec3.ZERO;
	/** Как сильно этот рывок уже вдавил его в палубу. */
	double brunt;
	/** В каком переносе игрок в последний раз сообщил об ударе. */
	int struck;
	/** Сколько тиков подряд его голова внутри блока конструкции. */
	int buried;

	// итог последнего хода: по нему игра решает, упёрлось ли существо и стоит ли

	/** Ход считал движок; иначе — сама игра. */
	boolean walked;
	/** Стены, в которые упёрлось: направления от них. */
	final List<Vec3> walls = new ArrayList<>(4);

	public static @Nullable Ride of(Entity entity) {
		return ((Holder) entity).dragonfly$ride();
	}

	static Ride now(Entity entity) {
		Ride ride = of(entity);
		if (ride == null) {
			ride = new Ride();
			((Holder) entity).dragonfly$ride(ride);
		}
		return ride;
	}

	/** Конструкция, с которой существо едет: сидящее едет туда же, куда его транспорт, а живущее во дворе — туда же, куда его блоки. */
	public static @Nullable Construct host(Entity entity) {
		Entity root = entity.getRootVehicle();
		if (resident(root)) {
			return Constructs.at(root.level(), root.getX(), root.getZ());
		}
		Ride ride = of(root);
		return ride == null || ride.host == 0 ? null : Constructs.of(entity.level()).get(ride.host);
	}

	/** Живёт ли оно во дворе: рамка, сиденье, лопасти мельницы. Гость туда зашёл на миг, и он не в счёт. */
	static boolean resident(Entity entity) {
		return Yard.contains(entity.getX()) && Visit.of(entity) == null;
	}

	/** Чьи блоки держат то, на чём оно сидит: сиденье или площадку лифта. Само оно в мире. {@code null} — сидит не на таком или не сидит вовсе. */
	static @Nullable Construct seat(Entity entity) {
		Entity root = entity.getRootVehicle();
		return root != entity && resident(root) ? Constructs.at(root.level(), root.getX(), root.getZ()) : null;
	}

	/** Номер конструкции, с которой существо едет по словам сервера; 0 — ни с какой. */
	public static long told(Entity entity) {
		Construct seat = seat(entity);
		Ride ride = of(entity.getRootVehicle());
		return seat != null ? seat.id : ride == null ? 0 : ride.told;
	}

	/** Конструкция, от которой сервер отсчитывает места существа в пакетах. */
	private static @Nullable Construct origin(Entity entity) {
		Ride ride = of(entity.getRootVehicle());
		return ride == null || ride.told == 0 ? null : Constructs.of(entity.level()).get(ride.told);
	}

	/** Место из пакета — где оно у игрока: конструкция у него чуть позади той, что на сервере. */
	public static Vec3 seen(Entity entity, Vec3 at) {
		Construct origin = origin(entity);
		return origin == null ? at : moved(entity, at, origin.known(), origin.frame());
	}

	/** То же для взгляда по компасу. */
	public static float seen(Entity entity, float yaw) {
		Construct origin = origin(entity);
		return origin == null ? yaw : yaw + origin.known().yawTo(origin.frame());
	}

	public long host() {
		return host;
	}

	/** Куда его несёт, кроме собственного хода, блоков за тик. */
	public Vec3 drift() {
		return drift;
	}

	/** Больше ни на чём не стоит и ни с кем не едет. */
	void leave() {
		part();
		drift = Vec3.ZERO;
		footing.on = 0;
		perched = false;
		steady();
	}

	/** Рядом конструкции больше нет. Куда несёт, туда и несёт. */
	void part() {
		host = 0;
		unsure = railed = false;
		spine.body = 0;
	}

	/** Под ногами новая опора: рывки прежней забыты. */
	private void steady() {
		lag = Vec3.ZERO;
		brunt = 0;
	}

	/** Перенос {@code tick} сдвинул его на {@code by}. Если {@code pace} тиков сервера — ноль, конструкции у игрока замерли, а скорость осталась. */
	void shoved(int tick, Vec3 by, double pace) {
		if (pace > 0) {
			shove = by.scale(1 / pace);
		}
		shoved = tick;
	}

	/** Куда его увёз предыдущий перенос. */
	Vec3 shove(int tick) {
		return shoved == tick - 1 ? shove : Vec3.ZERO;
	}

	// что нужно ходу игры

	/** Считал ли последний ход движок. */
	public boolean walked() {
		return walked;
	}

	/** Стоит ли оно после этого хода. */
	public boolean grounded() {
		return footing.on != 0;
	}

	public boolean onConstruct() {
		return footing.on == 2;
	}

	/** Упёрлось ли в стену. */
	public boolean blocked() {
		return !walls.isEmpty();
	}

	/** Скорость без той части, что ведёт в стены: вдоль повёрнутой стены существо скользит так же, как вдоль прямой. */
	public Vec3 clip(Vec3 velocity) {
		for (Vec3 wall : walls) {
			double into = velocity.dot(wall);
			if (into < 0) {
				velocity = velocity.subtract(wall.scale(into));
			}
		}
		return velocity;
	}

	public Footing footing() {
		return footing;
	}

	void footing(Footing now) {
		if (now.on != 2 || now.body != footing.body) {
			steady();
		}
		copy(now, footing);
	}

	static void copy(Footing from, Footing to) {
		to.on = from.on;
		to.body = from.body;
		to.blockX = from.blockX;
		to.blockY = from.blockY;
		to.blockZ = from.blockZ;
		to.normalX = from.normalX;
		to.normalY = from.normalY;
		to.normalZ = from.normalZ;
		to.localX = from.localX;
		to.localY = from.localY;
		to.localZ = from.localZ;
	}

	static void copy(Spine from, Spine to) {
		to.body = from.body;
		to.side = from.side;
	}

	/**
	 * Ход окончен: опора могла смениться, а с нею и то, от чего отсчитывается скорость.
	 *
	 * @param with конструкция, вместе с которой движется опора; {@code null} — опора стоит в мире
	 */
	void stand(Entity entity, Footing now, @Nullable Construct with) {
		if (now.on != 0) {
			Vec3 under = with == null ? Vec3.ZERO : with.speed(Figure.pivot(entity));
			long next = with == null ? 0 : with.id;
			if (footing.on == 0 || host != next) {
				lands(entity, under.y);
				rebase(entity, under);
			}
			drift = under;
			host = next;
			deck = with == null ? Vec3.ZERO : with.speedNow(Figure.pivot(entity));
		}
		footing(now);
	}

	/**
	 * Существо садится на то, что само движется вверх на {@code up} за тик. Высота падения в игре — это скорость относительно опоры:
	 * поднимающаяся палуба бьёт сильнее, а уходящая вниз — слабее неподвижной.
	 */
	void lands(Entity entity, double up) {
		entity.fallDistance = Blow.fallen(entity.fallDistance, up - drift.y);
		drift = new Vec3(drift.x, up, drift.z);
	}

	/** Скорость существа теперь отсчитывается от того, что само движется на {@code under} за тик; своя скорость в мире у него прежняя. */
	void rebase(Entity entity, Vec3 under) {
		Vec3 change = drift.subtract(under);
		if (change.horizontalDistanceSqr() > 1e-8) {
			entity.setDeltaMovement(entity.getDeltaMovement().add(change.x, 0, change.z));
		}
		drift = under;
	}

	/**
	 * Вода конструкции движется вместе с ней и держит того, кто в ней: дальше его скорость — относительно воды. Нырнул — и всё, чем он
	 * летел быстрее неё, осталось при нём.
	 */
	void floats(Entity entity, Construct in) {
		Vec3 under = in.speed(in.ridden(Figure.pivot(entity)));
		if (afloat != in.id) {
			entity.setDeltaMovement(entity.getDeltaMovement().add(drift).subtract(under));
			afloat = in.id;
		}
		host = in.id;
		drift = under;
	}

	/** Вода его больше не держит. */
	void surfaces() {
		afloat = 0;
	}

	/** Игра заново считает, кто в какой воде. */
	public static void dry(Entity entity) {
		Ride ride = of(entity);
		if (ride != null) {
			ride.bath = 0;
		}
	}

	/** Существо встретило жидкость, которую назвал {@link Depths}. */
	public static void bathe(Entity entity, FluidState fluid) {
		Construct construct = Depths.owner(fluid);
		Walking walking = construct == null ? null : Constructs.of(entity.level()).walking();
		if (walking != null) {
			walking.bathe(entity, construct);
		}
	}

	/** В воде ли оно, которую везёт конструкция. */
	public static boolean bathes(Entity entity) {
		Ride ride = of(entity);
		return ride != null && ride.bath != 0;
	}

	/** Чем перенос отличился от движения конструкции. */
	public Vec3 slip() {
		return slip;
	}

	void slip(Vec3 slip) {
		this.slip = slip;
	}

	// переезд вместе с конструкцией

	/** Переносит существо и всех, кто на нём, так, как сдвинулась конструкция: место, взгляд и то, к чему оно плавно идёт. */
	public static void shift(Entity entity, Frame from, Frame to) {
		if (from == to) {
			return;
		}
		InterpolationHandler way = entity.getInterpolation();
		if (way != null) {
			way.interpolationData.position = moved(entity, way.interpolationData.position, from, to);
			if (way.previousTickPosition != null) {
				way.previousTickPosition = moved(entity, way.previousTickPosition, from, to);
			}
		}
		Vec3 at = moved(entity, entity.position(), from, to);
		entity.setPos(at.x, at.y, at.z);
		old(entity, from, to);
		if (entity instanceof Projectile) {
			point(entity, from, to);
		} else {
			turn(entity, from.yawTo(to));
		}
		for (Entity passenger : entity.getPassengers()) {
			shift(passenger, from, to);
		}
		if (entity instanceof ServerPlayer player) {
			((Standing.Listener) player.connection).dragonfly$carried(from, to);
		}
	}

	/** Переносит только то, к чему существо плавно идёт: видно его там же, где было. */
	static void aim(Entity entity, Frame from, Frame to) {
		InterpolationHandler way = entity.getInterpolation();
		if (way != null && way.hasActiveInterpolation()) {
			way.interpolationData.position = moved(entity, way.interpolationData.position, from, to);
			way.interpolationData.yRot += from.yawTo(to);
		}
		if (entity instanceof LivingEntity living) {
			living.lerpYHeadRot += from.yawTo(to);
		}
	}

	/** Место прошлого тика: от него игра рисует существо между тиками и по нему решает, шло ли оно. */
	static void old(Entity entity, Frame from, Frame to) {
		Vec3 old = moved(entity, new Vec3(entity.xo, entity.yo, entity.zo), from, to);
		entity.xo = entity.xOld = old.x;
		entity.yo = entity.yOld = old.y;
		entity.zo = entity.zOld = old.z;
	}

	static void old(Entity entity, Vec3 by) {
		entity.xo = entity.xOld += by.x;
		entity.yo = entity.yOld += by.y;
		entity.zo = entity.zOld += by.z;
	}

	/** Поворачивает по компасу взгляд, тело и скорость. */
	static void turn(Entity entity, float degrees) {
		if (degrees == 0) {
			return;
		}
		entity.setYRot(entity.getYRot() + degrees);
		entity.yRotO += degrees;
		entity.setDeltaMovement(entity.getDeltaMovement().yRot(-degrees * Mth.DEG_TO_RAD));
		if (entity instanceof MinecartFurnace furnace) {
			furnace.push = furnace.push.yRot(-degrees * Mth.DEG_TO_RAD);
		}
		InterpolationHandler way = entity.getInterpolation();
		if (way != null) {
			way.interpolationData.yRot += degrees;
			if (way.previousTickRot != null) {
				way.previousTickRot = new Vec2(way.previousTickRot.x, way.previousTickRot.y + degrees);
			}
		}
		if (entity instanceof LivingEntity living) {
			living.yBodyRot += degrees;
			living.yBodyRotO += degrees;
			living.yHeadRot += degrees;
			living.yHeadRotO += degrees;
			living.lerpYHeadRot += degrees;
		}
	}

	/** Застрявшая стрела поворачивается вместе с блоком во все стороны. Углы у снарядов свои: не взгляда, а полёта. */
	static void point(Entity entity, Frame from, Frame to) {
		double yaw = entity.getYRot() * Mth.DEG_TO_RAD, pitch = entity.getXRot() * Mth.DEG_TO_RAD;
		Vec3 way = to.turnOut(from.turnIn(new Vec3(Math.sin(yaw) * Math.cos(pitch), Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch))));
		float side = Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(way.x, way.z)) - entity.getYRot());
		float up = (float) Math.toDegrees(Math.atan2(way.y, way.horizontalDistance())) - entity.getXRot();
		entity.setYRot(entity.getYRot() + side);
		entity.yRotO += side;
		entity.setXRot(entity.getXRot() + up);
		entity.xRotO += up;
	}

	/** Куда переехали ноги существа. За конструкцию оно держится серединой нижнего куба, а стоит по-прежнему отвесно. */
	public static Vec3 moved(Entity entity, Vec3 feet, Frame from, Frame to) {
		double core = Figure.core(entity);
		return moved(feet.add(0, core, 0), from, to).subtract(0, core, 0);
	}

	public static Vec3 moved(Vec3 at, Frame from, Frame to) {
		Vec3 local = from.in(at.x, at.y, at.z);
		return to.out(local.x, local.y, local.z);
	}
}
