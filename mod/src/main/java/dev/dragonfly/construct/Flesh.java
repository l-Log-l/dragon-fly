package dev.dragonfly.construct;

import dev.dragonfly.api.Embodied;
import dev.dragonfly.api.Embodied.Limb;
import dev.dragonfly.engine.protocol.Boxes;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.engine.protocol.Pose;
import dev.dragonfly.engine.protocol.Pressed;
import dev.dragonfly.entity.Hard;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.entity.Weight;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.FlyingAnimal;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.entity.monster.Ghast;
import net.minecraft.world.entity.monster.Phantom;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.jspecify.annotations.Nullable;

/**
 * Существа рядом с конструкциями — тела и для движка: ящик остаётся лежать на голове, застревает между коровами, а корабль их продавит.
 * Водит их по-прежнему игра, см. {@link dev.dragonfly.entity.Walking}. Движок знает, где они, куда идут и с какой силой могут держаться.
 *
 * <p>Конструкция, на которой существо едет, его тела не замечает: вес и шаги ей передаёт ход.
 */
public final class Flesh {
	/** Тело появляется, когда до конструкции осталось столько блоков, и ещё её путь за тик. */
	private static final double NEAR = 0.5;
	/** Столько собственных весов удержит на себе стоящий. Герой игры носит в карманах тысячи кубометров золота. */
	private static final float STRONG = 100;
	/** А вбок он держится только трением подошв; лодка на воде, вагонетка на рельсах — и того слабее. Доля веса. */
	private static final float SOLES = 0.7f, WHEELS = 0.1f;
	/** Пловца держит вода, летуна — крылья. Весов. */
	private static final float AFLOAT = 1.5f, WINGS = 3;
	private static final float GRAVITY = 9.81f, TICKS = 20;
	/** Дальше этого за тик не ходят, а телепортируются, блоков. */
	private static final double LEAP = 5;
	/** Пакеты игрока приходят неровно, и скорость его сглажена: столько от прежней остаётся за тик. */
	private static final double SMOOTH = 0.5;
	/** Груз лежит чуть выше коробки игры: коснись он её, игра решит, что над головой нет места, и уложит игрока ползти. Модель и так выше неё. */
	public static final double CROWN = 1 / 32.0;
	private static final float UNITS = 256;
	private static final Quaterniondc UPRIGHT = new Quaterniond();

	private final ServerLevel level;
	private final ServerConstructs constructs;
	private final Handles handles;
	private final Reference2ObjectOpenHashMap<Entity, One> known = new Reference2ObjectOpenHashMap<>();
	private final Long2ObjectOpenHashMap<One> byBody = new Long2ObjectOpenHashMap<>();
	private int tick;

	/** Существо и его тела. */
	private static final class One {
		final Entity entity;
		final List<Part> parts = new ArrayList<>(1);
		int seen;

		One(Entity entity) {
			this.entity = entity;
		}

		/** Лежит ли на нём что-нибудь. */
		boolean pressed() {
			for (Part part : parts) {
				if (part.load != Vec3.ZERO) {
					return true;
				}
			}
			return false;
		}
	}

	/** Одно тело, каким его знает движок. */
	private static final class Part {
		final long id;
		short[] corners = {};
		float mass;
		/** Где оно было в прошлом тике; {@code null} — ещё нигде. */
		@Nullable Vec3 at;
		final Quaterniond turn = new Quaterniond();
		Vec3 way = Vec3.ZERO;
		/** Последний приказ: повторять его незачем. */
		@Nullable Pose pose;
		float[] told = {};
		long rides;
		/** С какой силой на него давят. */
		Vec3 load = Vec3.ZERO;

		Part(long id) {
			this.id = id;
		}
	}

	Flesh(ServerLevel level, ServerConstructs constructs, Handles handles) {
		this.level = level;
		this.constructs = constructs;
		this.handles = handles;
	}

	/** Видел ли движок это существо в последнем шаге: тогда импульс при ударе корабль уже отдал, и скорость у него — та, что после удара. */
	public boolean knows(Entity entity) {
		return known.containsKey(entity);
	}

	/** С какой силой на существо давят конструкции, Н. */
	public Vec3 load(Entity entity) {
		One one = known.get(entity);
		Vec3 all = Vec3.ZERO;
		if (one != null) {
			for (Part part : one.parts) {
				all = all.add(part.load);
			}
		}
		return all;
	}

	/** Движок новый и никого не знает. */
	void forget() {
		known.values().forEach(one -> one.parts.forEach(part -> handles.release(part.id)));
		known.clear();
		byBody.clear();
	}

	/** Что вышло из последнего шага. */
	void pressed(Pressed now) {
		One one = byBody.get(now.body);
		if (one == null) {
			return;
		}
		for (int i = 0; i < one.parts.size(); i++) {
			Part part = one.parts.get(i);
			if (part.id == now.body) {
				Vec3 load = new Vec3(now.loadX, now.loadY, now.loadZ);
				// меньше ньютона — это уже отпустили
				part.load = load.lengthSqr() < 1 ? Vec3.ZERO : load;
				if (one.entity instanceof Embodied body && !one.entity.isRemoved()) {
					body.pressed(i, part.load, new Vec3(now.strayedX, now.strayedY, now.strayedZ));
				}
				return;
			}
		}
	}

	/** Все сходили. Движку говорят о тех, кто рядом с конструкциями на ходу; у спящей помнят тех, кто уже был. */
	void lead(Orders orders) {
		tick++;
		for (ServerConstruct construct : constructs.all()) {
			if (!construct.embodied() || construct.asleep() || construct.held()) {
				continue;
			}
			double reach = NEAR + construct.rush();
			AABB box = construct.box().inflate(reach);
			for (Entity entity : level.getEntities((Entity) null, construct.bounds().inflate(reach), Flesh::solid)) {
				One one = known.get(entity);
				if ((one == null || one.seen != tick) && Ride.host(entity) != construct && construct.frame().in(entity.getBoundingBox()).intersects(box) && stays(entity, one)) {
					if (one == null) {
						one = new One(entity);
						known.put(entity, one);
					}
					see(one, orders);
				}
			}
		}
		for (One one : List.copyOf(known.values())) {
			if (one.seen != tick) {
				if (solid(one.entity) && one.entity.level() == level && stays(one.entity, one) && beside(one.entity)) {
					see(one, orders);
				} else {
					known.remove(one.entity);
					one.parts.forEach(part -> drop(part, orders));
				}
			}
		}
	}

	private void drop(Part part, Orders orders) {
		orders.remove(part.id);
		byBody.remove(part.id);
		handles.release(part.id);
	}

	/** Есть ли рядом конструкция, с которой оно не едет. */
	private boolean beside(Entity entity) {
		AABB box = entity.getBoundingBox();
		for (ServerConstruct construct : constructs.near(box.inflate(NEAR))) {
			if (Ride.host(entity) != construct && construct.frame().in(box).intersects(construct.box().inflate(NEAR))) {
				return true;
			}
		}
		return false;
	}

	/** Можно ли о такое удариться. Вещи, опыт и снаряды корабль не замечает. */
	private static boolean solid(Entity entity) {
		return (entity instanceof LivingEntity || entity instanceof VehicleEntity || entity instanceof Embodied || Hard.is(entity)) && entity.isAlive() && !entity.isSpectator()
				&& !entity.noPhysics && entity.getBbWidth() > 0 && !Yard.contains(entity.getX());
	}

	/**
	 * Есть ли ему на чём держаться. Кто падает или подпрыгнул, того ведёт один ход: он и посадит его на палубу, и ударит о неё. Но кто взлетел
	 * с ящиком на голове, тот остаётся под ним.
	 */
	private static boolean stays(Entity entity, @Nullable One one) {
		return holds(entity) || one != null && one.pressed();
	}

	/** Держится ли оно за что-нибудь: за землю, за воду, крыльями. */
	public static boolean holds(Entity entity) {
		Entity root = entity.getRootVehicle();
		return entity instanceof Embodied || root.onGround() || root.isInWater() || root.isInLava() || statue(root) || flies(root) || climbs(root);
	}

	/** Стоит намертво: без воли, прилип к стене. */
	private static boolean statue(Entity entity) {
		return entity instanceof Mob mob && mob.isNoAi() || entity instanceof Shulker || !(entity instanceof LivingEntity) && entity.isNoGravity();
	}

	private static boolean flies(Entity entity) {
		return entity.isNoGravity() || entity instanceof FlyingAnimal bird && bird.isFlying() || entity instanceof Ghast || entity instanceof HappyGhast || entity instanceof Phantom
				|| entity instanceof Player player && player.getAbilities().flying;
	}

	private static boolean climbs(Entity entity) {
		return entity instanceof LivingEntity living && (living.onClimbable() || living.isSleeping());
	}

	private void see(One one, Orders orders) {
		one.seen = tick;
		Entity entity = one.entity;
		Construct host = Ride.host(entity);
		List<Limb> limbs = entity instanceof Embodied body ? body.limbs() : List.of(whole(one));
		while (one.parts.size() > limbs.size()) {
			drop(one.parts.removeLast(), orders);
		}
		for (int i = 0; i < limbs.size(); i++) {
			if (i == one.parts.size()) {
				Part part = new Part(handles.next());
				one.parts.add(part);
				byBody.put(part.id, one);
			}
			lead(one.parts.get(i), limbs.get(i), host == null ? 0 : host.id, entity instanceof Player, orders);
		}
	}

	/** Обычное существо: одна коробка, та же, что у игры. */
	private static Limb whole(One one) {
		Entity entity = one.entity, root = entity.getRootVehicle();
		float mass = Weight.of(entity), weight = mass * GRAVITY;
		float up = 0, down = weight, side = 0;
		if (statue(root)) {
			up = down = side = STRONG * weight;
		} else if (root.onGround() || climbs(root)) {
			up = STRONG * weight;
			// тяжёлая ноша прижимает подошвы сильнее; четверть веса туда-сюда никого будить не должна
			double pressed = one.parts.isEmpty() ? 0 : Math.max(-one.parts.getFirst().load.y / weight, 0);
			side = (float) (1 + Math.floor(pressed * 4) / 4) * weight * (root instanceof LivingEntity ? SOLES : WHEELS);
		} else if (flies(root)) {
			up = down = side = WINGS * weight;
		} else if (root.isInWater() || root.isInLava()) {
			up = AFLOAT * weight;
			side = WHEELS * weight;
		}
		AABB box = entity.getBoundingBox().move(entity.position().reverse());
		return new Limb(List.of(box.setMaxY(box.maxY + CROWN)), entity.position(), UPRIGHT, null, mass, new Vec3(-side, -down, -side), new Vec3(side, up, side));
	}

	private static void lead(Part part, Limb limb, long rides, boolean uneven, Orders orders) {
		short[] corners = corners(limb.boxes());
		if (part.mass != limb.mass() || !Arrays.equals(part.corners, corners)) {
			part.mass = limb.mass();
			part.corners = corners;
			orders.being(part.id, new Boxes(corners), limb.mass());
		}
		Vec3 at = limb.at(), way = part.at == null ? Vec3.ZERO : at.subtract(part.at).scale(TICKS), turn = part.at == null ? Vec3.ZERO : spin(part.turn, limb.turn());
		if (way.lengthSqr() > LEAP * LEAP * TICKS * TICKS) {
			way = turn = Vec3.ZERO;
		} else if (limb.way() != null) {
			way = limb.way();
		} else if (uneven) {
			way = way.lerp(part.way, SMOOTH);
			way = way.lengthSqr() < 1e-4 ? Vec3.ZERO : way;
		}
		part.at = at;
		part.turn.set(limb.turn());
		part.way = way;
		Pose pose = Pose.of(at.x, at.y, at.z, limb.turn());
		Vec3 low = limb.low(), high = limb.high();
		float[] now = {(float) way.x, (float) way.y, (float) way.z, (float) turn.x, (float) turn.y, (float) turn.z,
				(float) low.x, (float) low.y, (float) low.z, (float) high.x, (float) high.y, (float) high.z};
		if (part.rides != rides || !pose.equals(part.pose) || !Arrays.equals(now, part.told)) {
			part.pose = pose;
			part.told = now;
			part.rides = rides;
			orders.lead(part.id, pose, now[0], now[1], now[2], now[3], now[4], now[5], now[6], now[7], now[8], now[9], now[10], now[11], rides);
		}
	}

	private static short[] corners(List<AABB> boxes) {
		short[] corners = new short[boxes.size() * 6];
		int i = 0;
		for (AABB box : boxes) {
			for (double c : new double[] {box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ}) {
				corners[i++] = (short) Math.clamp(Math.round(c * UNITS), Short.MIN_VALUE, Short.MAX_VALUE);
			}
		}
		return corners;
	}

	/** С какой скоростью надо поворачиваться, чтобы за тик перейти от одного поворота к другому, рад/с. */
	private static Vec3 spin(Quaterniond from, Quaterniondc to) {
		if (from.equals(to)) {
			return Vec3.ZERO;
		}
		Quaterniond by = new Quaterniond(to).mul(new Quaterniond(from).conjugate()).normalize();
		if (by.w < 0) {
			by.set(-by.x, -by.y, -by.z, -by.w);
		}
		double sine = Math.sqrt(by.x * by.x + by.y * by.y + by.z * by.z);
		return sine < 1e-7 ? Vec3.ZERO : new Vec3(by.x, by.y, by.z).scale(2 * Math.atan2(sine, by.w) * TICKS / sine);
	}
}
