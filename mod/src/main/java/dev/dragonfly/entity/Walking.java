package dev.dragonfly.entity;

import dev.dragonfly.DragonFly;
import dev.dragonfly.api.Embodied;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Flesh;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.engine.EngineWorld;
import dev.dragonfly.engine.protocol.Bump;
import dev.dragonfly.engine.protocol.Footing;
import dev.dragonfly.engine.protocol.Ids;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.engine.protocol.Pose;
import dev.dragonfly.engine.protocol.Solids;
import dev.dragonfly.engine.protocol.Tread;
import dev.dragonfly.engine.protocol.Walker;
import dev.dragonfly.net.BlowPayload;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.objects.Reference2DoubleMap;
import it.unimi.dsi.fastutil.objects.Reference2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/**
 * Ход существ среди конструкций одного измерения: свой шаг, езда на палубе, толчки стен и полёт по инерции. Считает его движок,
 * один и тот же на сервере и у игрока; здесь — только разговор с ним. Кого конструкции не коснулись, того ведёт сама игра.
 */
public class Walking {
	/** Кто живёт во дворе вместе с блоками, кроме рамок и картин. */
	public static final TagKey<EntityType<?>> STAYS = TagKey.create(Registries.ENTITY_TYPE, DragonFly.id("stays_in_yard"));

	/** Путь вдоль стены или склона длиннее прямого во столько раз, не больше. */
	private static final double SPREAD = 1.6;
	private static final double SKIN = 0.1;
	private static final double TOUCH = 0.02;
	/** Насколько близко к конструкции воздух движется вместе с ней, блоков, и какую долю отставания он отнимает за тик. */
	private static final double REACH = 3, AIR = 0.1;
	/** Торможение в открытом воздухе, доля на блок пути: на предельной скорости падения оно равно тяготению игры. */
	private static final double DRAG = 0.0052;
	/** Насколько ниже подошвы ищется опора того, кто прислал только своё место, блоков. */
	private static final float PROBE = 1 / 16f;
	/** Медленнее этого уже не несёт, блоков за тик. */
	private static final double STILL = 1e-4;
	/** Такую медленную конструкцию игрок видит там же, где она на сервере, блоков за тик. */
	private static final double SLOW = 0.01;
	/** С такой силой существо давит плечом: сколько даёт трение его ног. */
	private static final float PUSH = 0.7f;
	/** Тяготение у конструкций и у существ, блоков/с². Прыгают существа выше, чем позволил бы их вес: толчок приводится к нему. */
	private static final float GRAVITY = 9.81f, FALLING = 32;
	private static final float TICKS = 20;
	/** Стена быстрее этого не толкает, а сбивает с ног, и подбрасывает не выше: как отбрасывает удар в игре. Блоков за тик. */
	public static final double TOSS = 0.15;
	private static final double HOP = 0.4;
	/** Сколько рывка палубы ноги гасят за тик и с каким непогашенным ещё устоят; крадущийся держится вдвое крепче. Блоков за тик. */
	private static final double GRIP = 0.15, HOLD = 0.3;
	/** Столько тиков прижатый не задыхается. Меньше этого, не считая задержки связи, опаздывает и игрок. */
	private static final int BREATH = 10;
	/** Настолько вагонетка корабля задевает блоки за бортом без последствий: коробка её прямая, а корабль — нет. Блоков. */
	private static final double SCRAPE = 0.2;
	/** Дальше этого за тик не ходят, а телепортируются, блоков. */
	private static final double LEAP = 5;
	/**
	 * Собирать блоки вокруг летящего приходится во все стороны: вдоль стены корабля он уходит куда угодно. Поэтому длинный шаг делится на
	 * такие: иначе у вещи, сорвавшейся с быстрого корабля, набралось бы два миллиона клеток.
	 */
	private static final double STRIDE = 2;
	/** Дальше этого за тик никто не идёт и никого не несёт: то же число, что у движка. */
	private static final double FAR = 64;
	/** На столько вглубь блоков может оказаться тот, кого оттуда ещё вытолкнут: за рельефом перенос смотрит чуть дальше. */
	private static final double FREE = 0.35;

	private final Level level;
	private final Constructs<?> constructs;
	/** Все, кто сейчас на конструкциях или летит, сорвавшись с них. */
	private final Set<Entity> riders = new ReferenceOpenHashSet<>();
	/** Кого перенесли в этом тике. */
	private final List<Entity> carried = new ArrayList<>();
	/** У кого сменилась конструкция, а игроки об этом ещё не знают. */
	private final Set<Entity> changed = new ReferenceOpenHashSet<>();
	/** Жители двора, на которых сидят: сиденья, движущиеся части. Сами они у своих блоков, а седоки — в мире, там, где это место видно. */
	private final Set<Entity> benches = new ReferenceOpenHashSet<>();
	/** Кого на них перенесли в этом тике. */
	private final List<Entity> seated = new ArrayList<>();
	/** Кого перенос может задеть и как далеко конструкция сдвинулась в том месте. */
	private final Reference2DoubleOpenHashMap<Entity> near = new Reference2DoubleOpenHashMap<>();

	private final Walker walker = new Walker();
	private final Tread tread = new Tread();
	private final Bump bump = new Bump();
	private final Solids solids = new Solids();
	private final Ids through = new Ids();
	/** О что оно уже опёрлось плечом на этом шаге. */
	private final List<Lean> leans = new ArrayList<>();
	private double baseX, baseY, baseZ;
	/** Который это перенос. */
	private int tick;

	public Walking(Level level, Constructs<?> constructs) {
		this.level = level;
		this.constructs = constructs;
	}

	public Set<Entity> riders() {
		return riders;
	}

	/** Кого перенесли в этом тике: в кадрах между тиками их показывают на пути. */
	public List<Entity> carried() {
		return carried;
	}

	/** Кого перенесли в этом тике вместе с тем, на чём они сидят во дворе. */
	public List<Entity> seated() {
		return seated;
	}

	/** На жителе двора кто-то сидит. */
	public void bench(Entity resident) {
		benches.add(resident);
	}

	/**
	 * Двигают ли конструкции такое существо. Снаряды летят сами: конструкция для них — цель, пока они в ней не застрянут. Поплавок удочки
	 * держит её вода.
	 */
	private static boolean rides(Entity entity) {
		return !entity.noPhysics && !entity.isPassenger() && (!(entity instanceof BlockAttachedEntity) || entity instanceof LeashFenceKnotEntity && Ride.of(entity) != null)
				&& (!(entity instanceof Projectile) || stuck(entity) || entity instanceof FishingHook && Ride.of(entity) != null);
	}

	/** Сидит ли оно на месте намертво: застрявшая стрела, узел поводка, кристалл, стойка без веса. Такое едет вместе с блоками, как приклеенное. */
	private static boolean stuck(Entity entity) {
		return rooted(entity) || (entity instanceof Projectile ? entity instanceof AbstractArrow arrow && arrow.isInGround() : !(entity instanceof LivingEntity) && entity.getGravity() == 0);
	}

	private static boolean rooted(Entity entity) {
		return entity instanceof Embodied body && body.rooted();
	}

	/** Движется ли существо здесь само. Остальных ведёт другая сторона: игроков — их клиент, а у клиента — сервер. */
	private boolean own(Entity entity) {
		return entity.isLocalInstanceAuthoritative() || level.isClientSide() && entity.getInterpolation() == null;
	}

	/** Замерло ли оно, пока ему не на что ступить: конструкция уже едет, а блоки её ещё не пришли. */
	protected boolean waits(Entity entity) {
		return false;
	}

	// свой шаг

	/** Шаг существа. {@code null} — конструкции ни при чём, решит сама игра. */
	public @Nullable Vec3 walk(Entity entity, Vec3 motion) {
		if (waits(entity)) {
			return Vec3.ZERO;
		}
		Ride ride = Ride.of(entity);
		if (Yard.contains(entity.getX())) {
			// в гостях: вокруг него обычные блоки двора, справится игра
			if (ride != null) {
				ride.walked = false;
			}
			return null;
		}
		AABB box = entity.getBoundingBox();
		AABB path = box.expandTowards(motion).inflate(SKIN, SKIN + entity.maxUpStep(), SKIN);
		EngineWorld engine = (ride == null || !ride.leads) && constructs.touches(Figure.room(path, box)) ? constructs.engine() : null;
		if (engine == null) {
			if (ride != null) {
				ride.unsure = ride.walked = ride.perched = false;
				ride.footing.on = 0;
				ride.spine.body = 0;
			}
			return null;
		}
		ride = Ride.now(entity);
		boolean own = own(entity), fresh = ride.unsure, touched = false;
		ride.unsure = false;
		describe(entity, ride);
		double length = Math.min(motion.length(), FAR);
		int parts = Math.max(Mth.ceil(length / STRIDE), 1);
		Vec3 part = parts == 1 ? motion : motion.scale(length / motion.length() / parts);
		double far = part.length() * SPREAD + SKIN;
		ride.walls.clear();
		leans.clear();
		for (int i = 0; i < parts; i++) {
			if (i > 0) {
				walker.feetX = tread.feetX;
				walker.feetY = tread.feetY;
				walker.feetZ = tread.feetZ;
				Ride.copy(tread.footing, walker.footing);
				Ride.copy(tread.spine, walker.spine);
			}
			AABB space = here(entity).inflate(far, far + entity.maxUpStep(), far);
			gather(entity, space);
			level.getEntityCollisions(entity, space).forEach(this::add);
			through.clear();
			// вкопанного на земле не отодвинет и корабль: что его задевает, то толкается с его телом, а не с коробкой
			boolean rooted = entity.onGround() && rooted(entity);
			if (!own || rooted) {
				// игрок видел чужие корабли там, где они были чуть раньше, и мимо них уже прошёл
				for (Construct construct : constructs.near(space)) {
					if (construct.id != ride.host && (rooted || construct instanceof ServerConstruct ship && ship.rush() > SLOW)) {
						through.add(construct.id);
					}
				}
			}
			touched |= step(engine, entity, ride, part);
		}
		Vec3 way = way(entity, motion);
		if ((!own || fresh) && tread.footing.on == 0) {
			// место пришло готовым, без падения: стоит ли оно, видно, если опустить его ещё чуть-чуть
			walker.feetX = tread.feetX;
			walker.feetY = tread.feetY;
			walker.feetZ = tread.feetZ;
			engine.questions().walk(walker, 0, -PROBE, 0, Pose.fixed(baseX), Pose.fixed(baseY), Pose.fixed(baseZ), solids, through);
			tread.read(engine.ask());
			touched |= tread.footing.on == 2;
		}
		Construct perch = tread.footing.on == 1 ? perch(entity, Pose.blocks(tread.feetY)) : null;
		ride.walked = touched;
		ride.perched = perch != null;
		if (!touched && perch == null) {
			ride.footing.on = 0;
			return null;
		}
		press(entity, ride, motion, own);
		if (own) {
			Ride.copy(tread.spine, ride.spine);
			ride.stand(entity, tread.footing, tread.footing.on == 2 ? constructs.get(tread.footing.body) : perch);
			remember(entity, ride);
		} else {
			// чем он опирается, видно и здесь, а как он при этом держится, сказал его клиент
			ride.footing(tread.footing);
			Construct deck = ride.onConstruct() ? constructs.get(ride.footing.body) : null;
			ride.deck = deck == null ? Vec3.ZERO : deck.speedNow(Figure.pivot(entity));
		}
		return touched ? way : null;
	}

	private record Lean(long body, Vec3 normal) {
	}

	/** Один отрезок шага: куда по нему дошло {@link #walker}, скажет {@link #tread}. Ответ — касались ли конструкции. */
	private boolean step(EngineWorld engine, Entity entity, Ride ride, Vec3 motion) {
		engine.questions().walk(walker, (float) motion.x, (float) motion.y, (float) motion.z, Pose.fixed(baseX), Pose.fixed(baseY), Pose.fixed(baseZ), solids, through);
		ByteBuffer answer = engine.ask();
		tread.read(answer);
		boolean touched = tread.footing.on == 2;
		for (int i = answer.getInt(); i > 0; i--) {
			bump.read(answer);
			Vec3 normal = new Vec3(bump.normalX, bump.normalY, bump.normalZ);
			ride.walls.add(normal);
			if (bump.body != 0) {
				touched = true;
				long body = bump.body;
				// в ту же стену оно упирается каждым отрезком, а толкает её один раз
				if (normal.dot(motion) < -1e-3 && leans.stream().noneMatch(one -> one.body == body && one.normal.dot(normal) > 0.999)) {
					leans.add(new Lean(body, normal));
					lean(entity, normal, body);
				}
			}
		}
		return touched;
	}

	/** Конструкция, на которой едет то существо, на чью спину или палубу встало это. */
	private @Nullable Construct perch(Entity entity, double feet) {
		AABB sole = entity.getBoundingBox();
		sole = new AABB(sole.minX, feet - TOUCH, sole.minZ, sole.maxX, feet + TOUCH, sole.maxZ);
		for (Entity other : level.getEntities(entity, sole, entity::canCollideWith)) {
			if (Math.abs(other.getBoundingBox().maxY - feet) < TOUCH) {
				return Ride.host(other);
			}
		}
		return null;
	}

	/** Насколько существо сдвинулось. Там, где ничто не помешало, — ровно на сколько просили: по равенству игра судит, упёрлось ли оно. */
	private Vec3 way(Entity entity, Vec3 motion) {
		AABB box = entity.getBoundingBox();
		double x = Pose.blocks(tread.feetX - middleX(box)), y = Pose.blocks(tread.feetY - Pose.fixed(box.minY)), z = Pose.blocks(tread.feetZ - middleZ(box));
		x = Math.abs(x - motion.x) < 1e-5 ? motion.x : x;
		z = Math.abs(z - motion.z) < 1e-5 ? motion.z : z;
		if (tread.footing.on == 0) {
			y = Math.abs(y - motion.y) < 1e-5 ? motion.y : y;
		} else if (y == motion.y) {
			y = Math.nextUp(y);
		}
		WorldBorder border = level.getWorldBorder();
		if (border.isInsideCloseToBorder(entity, box.expandTowards(x, y, z))) {
			List<VoxelShape> edge = List.of(border.getCollisionShape());
			x = Shapes.collide(Direction.Axis.X, box.move(0, y, 0), edge, x);
			z = Shapes.collide(Direction.Axis.Z, box.move(x, y, 0), edge, z);
		}
		return new Vec3(x, y, z);
	}

	private static long middleX(AABB box) {
		return Pose.fixed((box.minX + box.maxX) / 2);
	}

	private static long middleZ(AABB box) {
		return Pose.fixed((box.minZ + box.maxZ) / 2);
	}

	/** Описывает существо: какое оно, где стоит и на чём. */
	private void describe(Entity entity, @Nullable Ride ride) {
		AABB box = entity.getBoundingBox();
		walker.feetX = middleX(box);
		walker.feetY = Pose.fixed(box.minY);
		walker.feetZ = middleZ(box);
		walker.width = (float) box.getXsize();
		walker.height = (float) box.getYsize();
		walker.step = entity.maxUpStep();
		if (ride == null) {
			walker.footing.on = 0;
			walker.spine.body = 0;
		} else {
			Ride.copy(ride.footing, walker.footing);
			Ride.copy(ride.spine, walker.spine);
		}
	}

	/** Его коробка там, где сейчас {@link #walker}. */
	private AABB here(Entity entity) {
		AABB box = entity.getBoundingBox();
		return box.move(Pose.blocks(walker.feetX - middleX(box)), Pose.blocks(walker.feetY - Pose.fixed(box.minY)), Pose.blocks(walker.feetZ - middleZ(box)));
	}

	/** Собирает рельеф в этой коробке: форма части блоков зависит от того, кто идёт, поэтому называет её игра. */
	private void gather(Entity entity, AABB space) {
		Vec3 middle = space.getCenter();
		baseX = Math.floor(middle.x);
		baseY = Math.floor(middle.y);
		baseZ = Math.floor(middle.z);
		solids.clear();
		for (VoxelShape shape : level.getBlockCollisions(entity, space)) {
			add(shape);
		}
	}

	private void add(VoxelShape shape) {
		shape.forAllBoxes((lowX, lowY, lowZ, highX, highY, highZ) ->
				solids.add(lowX - baseX, lowY - baseY, lowZ - baseZ, highX - baseX, highY - baseY, highZ - baseZ));
	}

	// перенос

	/** Конструкции сдвинулись: кто-то едет на них, кого-то они толкнули, а кого-то несёт по воздуху. Раз в тик, раньше их хода. */
	public void carry() {
		tick++;
		carried.clear();
		near.clear();
		for (Construct construct : constructs.all()) {
			if (construct.moving()) {
				AABB space = construct.before().out(construct.box()).minmax(construct.bounds()).inflate(REACH), box = construct.box().inflate(REACH);
				for (Entity entity : level.getEntities((Entity) null, space, Walking::rides)) {
					AABB who = entity.getBoundingBox();
					if (!construct.before().in(who).minmax(construct.frame().in(who)).intersects(box)) {
						continue;
					}
					Vec3 pivot = Figure.pivot(entity);
					near.mergeDouble(entity, construct.ridden(pivot).distanceTo(pivot), Math::max);
				}
			}
		}
		for (Iterator<Entity> i = riders.iterator(); i.hasNext(); ) {
			Entity entity = i.next();
			if (entity.isRemoved() || entity.level() != level) {
				i.remove();
			} else if (rides(entity)) {
				near.putIfAbsent(entity, 0);
			}
		}
		for (Reference2DoubleMap.Entry<Entity> entry : near.reference2DoubleEntrySet()) {
			carry(entry.getKey(), entry.getDoubleValue());
		}
		seated.clear();
		benches.removeIf(bench -> bench.isRemoved() || !bench.isVehicle() || bench.level() != level || !drive(bench));
	}

	/** Везёт тех, кто сидит на жителе двора. {@code false} — корабля под ним нет. */
	private boolean drive(Entity bench) {
		Construct ship = Ride.host(bench);
		if (ship != null && ship.moving()) {
			for (Entity rider : bench.getPassengers()) {
				// лопасти на лопастях живут во дворе и сами
				if (!Yard.contains(rider.getX())) {
					Ride.shift(rider, ship.before(), ship.frame());
					seated.add(rider);
				}
			}
		}
		return ship != null;
	}

	private void carry(Entity entity, double moved) {
		Ride ride = Ride.of(entity);
		Construct host = ride == null ? null : constructs.get(ride.host);
		if (host != null && (host.frozen() || carriedFar(entity, host))) {
			// корабль не летел, а переставлен: замерший иначе и не сдвинется, а у игрока он так догоняет опоздавшие вести
			Ride.shift(entity, host.before(), host.frame());
			return;
		}
		if (ride != null && ride.leads && !ride.railed) {
			// вагонетка въезжает на палубу: борт её не отталкивает
			return;
		}
		if (ride != null && ride.railed && (host == null || swept(entity, host))) {
			ride.railed = false;
		}
		if (!own(entity) || stuck(entity) || waits(entity) || ride != null && (ride.railed || ride.unsure && host != null)) {
			if (host != null) {
				ride.slip(Vec3.ZERO);
				Ride.shift(entity, host.before(), host.frame());
				Vec3 under = host.speed(Figure.pivot(entity));
				if (ride.onConstruct() && !stuck(entity)) {
					// удержался ли игрок, решит его клиент, а насколько его вдавило, видно и здесь
					jolt(entity, ride, host.speedNow(Figure.pivot(entity)));
				}
				ride.drift = under;
				carried.add(entity);
			} else if (ride != null) {
				riders.remove(entity);
			}
			return;
		}
		Vec3 old = entity.position();
		Vec3 way = Vec3.ZERO;
		double time = 0;
		if (ride != null && !ride.onConstruct()) {
			fly(entity, ride, host);
			host = constructs.get(ride.host);
			// столько шагов сервера он пролетит за этот тик
			time = Math.min(pace(host), FAR / Math.max(ride.drift.length(), 1));
			way = ride.drift.scale(time);
		}
		EngineWorld engine = moved == 0 && still(way) ? null : constructs.engine();
		if (engine == null) {
			if (ride != null) {
				remember(entity, ride);
			}
			return;
		}
		Vec3 pivot = Figure.pivot(entity);
		ByteBuffer answer = tow(engine, entity, ride, way, ride != null && ride.onConstruct() && host != null ? host.ridden(pivot).subtract(pivot) : way);
		Hit hit = hardest(answer, entity, ride == null ? Vec3.ZERO : still(way) ? ride.shove(tick) : ride.drift, ride);
		boolean still = tread.feetX == walker.feetX && tread.feetY == walker.feetY && tread.feetZ == walker.feetZ;
		if (ride == null) {
			if (still && tread.footing.on != 2) {
				return;
			}
			ride = Ride.now(entity);
		}
		boolean stood = walker.footing.on == 2 && tread.footing.on == 2 && walker.footing.body == tread.footing.body;
		boolean ground = entity.onGround();
		ride.footing(tread.footing);
		Ride.copy(tread.spine, ride.spine);
		Vec3 now = still ? old : old.add(Pose.blocks(tread.feetX - walker.feetX), Pose.blocks(tread.feetY - walker.feetY), Pose.blocks(tread.feetZ - walker.feetZ));
		Vec3 loose = null;
		if (ride.onConstruct()) {
			host = constructs.get(ride.footing.body);
			pivot = now.add(0, Figure.core(entity), 0);
			Vec3 under = host == null ? Vec3.ZERO : host.speed(pivot);
			if (stood && host != null) {
				loose = jolt(entity, ride, host.speedNow(pivot));
			} else {
				// палуба догнала его снизу
				ride.lands(entity, under.y - Math.max(entity.getY() - entity.yo, 0));
				ride.deck = under;
			}
			ride.host = ride.footing.body;
			ride.drift = under;
		} else if (!ride.perched && (tread.footing.on == 1 || walker.footing.on != 2 && entity.onGround())) {
			ride.leave();
			host = null;
		} else if (walker.footing.on != 2) {
			// из-под кого опора ушла, тот летит дальше с её скоростью, а сбитый с места — со скоростью стены
			double steps = time == 0 && hit != null && hit.wall != null ? hit.wall.pace() : time;
			if (steps > 0) {
				ride.drift = tamed(new Vec3(tread.driftX, tread.driftY, tread.driftZ).scale(1 / steps));
			}
		}
		entity.setPos(now.x, now.y, now.z);
		if (host != null && host.moving()) {
			Ride.old(entity, host.before(), host.frame());
			Ride.turn(entity, host.before().yawTo(host.frame()));
			ride.slip(old.subtract(Ride.moved(entity, now, host.frame(), host.before())));
			for (Entity passenger : entity.getIndirectPassengers()) {
				Ride.old(passenger, host.before(), host.frame());
				Ride.turn(passenger, host.before().yawTo(host.frame()));
			}
		} else {
			Vec3 by = now.subtract(old);
			Ride.old(entity, by);
			ride.slip(old.subtract(now));
			entity.getIndirectPassengers().forEach(passenger -> Ride.old(passenger, by));
		}
		entity.getPassengers().forEach(entity::positionRider);
		ride.shoved(tick, now.subtract(old), hit != null && hit.wall != null ? hit.wall.pace() : pace(host));
		if (loose != null) {
			toss(entity, ride, loose, loose.distanceTo(ride.drift));
		}
		if (hit != null) {
			struck(entity, hit);
			shove(entity, ride, hit, ground);
		}
		remember(entity, ride);
		carried.add(entity);
	}

	private static boolean carriedFar(Entity entity, Construct host) {
		Vec3 pivot = Figure.pivot(entity);
		return host.ridden(pivot).distanceToSqr(pivot) > FAR * FAR;
	}

	private static Vec3 tamed(Vec3 way) {
		double far = way.length();
		return far <= FAR ? way : far < Double.POSITIVE_INFINITY ? way.scale(FAR / far) : Vec3.ZERO;
	}

	/** Спрашивает движок, куда унесло существо. {@code guess} — куда, скорее всего: рельеф собирается вдоль этого пути. */
	private ByteBuffer tow(EngineWorld engine, Entity entity, @Nullable Ride ride, Vec3 way, Vec3 guess) {
		describe(entity, ride);
		AABB space = entity.getBoundingBox().expandTowards(guess).inflate(FREE);
		for (boolean again = false; ; again = true) {
			gather(entity, space);
			engine.questions().carry(walker, (float) way.x, (float) way.y, (float) way.z, Pose.fixed(baseX), Pose.fixed(baseY), Pose.fixed(baseZ), solids);
			ByteBuffer answer = engine.ask();
			tread.read(answer);
			AABB need = new AABB(Pose.blocks(tread.lowX), Pose.blocks(tread.lowY), Pose.blocks(tread.lowZ), Pose.blocks(tread.highX), Pose.blocks(tread.highY), Pose.blocks(tread.highZ));
			// с догадкой нужное сошлось? Стена могла и толкнуть, и отвести в сторону
			if (again || space.minmax(need).equals(space)) {
				return answer;
			}
			space = need;
		}
	}

	private static double pace(@Nullable Construct host) {
		return host == null ? 1 : host.pace();
	}

	/** Въехала бы вагонетка вместе с палубой в блоки мира: низкий мост сметает её с рельсов. */
	private boolean swept(Entity cart, Construct host) {
		Vec3 at = cart.position();
		return host.moving() && own(cart) && bumps(cart, host, at, Ride.moved(cart, at, host.before(), host.frame()));
	}

	/** Упрётся ли вагонетка по дороге отсюда туда в мир или в другой корабль. В чём она уже стоит, то её не держит: край причала на стыке. */
	boolean bumps(Entity cart, Construct host, Vec3 from, Vec3 to) {
		AABB here = cart.getBoundingBox().deflate(SCRAPE).move(from.subtract(cart.position()));
		return !clear(cart, host, here.move(to.subtract(from))) && clear(cart, host, here);
	}

	/** Свободно ли это место от всех, кроме самого корабля: от блоков мира и других кораблей. */
	private boolean clear(Entity entity, Construct ship, AABB box) {
		for (VoxelShape shape : level.getBlockCollisions(entity, box)) {
			if (!shape.isEmpty()) {
				return false;
			}
		}
		return fits(entity, box, ship);
	}

	// удары

	/**
	 * Удар существа о преграду.
	 *
	 * @param wall чья это стена; {@code null} — рельеф
	 * @param normal от стены к существу
	 * @param coming как быстро стена шла к нему, блоков за тик
	 * @param closing как быстро они сближались
	 * @param push на столько удар сменил скорость существа: лёгкая стена и сама отлетает — если не отлетела уже в движке
	 */
	protected record Hit(@Nullable Construct wall, Vec3 normal, double coming, double closing, double push) {
		/** Скорость существа вдоль нормали после удара. */
		double after() {
			return coming - closing + push;
		}
	}

	/** Самый сильный из ударов этого переноса. {@code borne} — куда существо несло, блоков за тик. */
	private @Nullable Hit hardest(ByteBuffer answer, Entity entity, Vec3 borne, @Nullable Ride ride) {
		int count = answer.getInt();
		if (count == 0) {
			return null;
		}
		Vec3 own = new Vec3(entity.getX() - entity.xo, entity.getY() - entity.yo, entity.getZ() - entity.zo);
		if (own.lengthSqr() > LEAP * LEAP) {
			own = Vec3.ZERO;
		} else if (ride != null && ride.walked) {
			// в стену, о которую оно уже остановилось, оно больше не летит
			own = ride.clip(own);
		}
		Vec3 velocity = own.add(borne), at = Figure.pivot(entity);
		float mass = Weight.laden(entity);
		Hit hardest = null;
		for (int i = count; i > 0; i--) {
			bump.read(answer);
			Construct wall = bump.body == 0 ? null : constructs.get(bump.body);
			Vec3 normal = new Vec3(bump.normalX, bump.normalY, bump.normalZ);
			double coming = wall == null || wall.pace() == 0 ? 0 : bump.speed / wall.pace();
			double closing = coming - velocity.dot(normal);
			if (closing > (hardest == null ? STILL : hardest.closing)) {
				// встретились ещё в движке — он уносит ту скорость, что осталась у стены после удара: средняя за тик помнит и прежнюю
				double push = met(entity, wall) ? closing - Math.max(coming - wall.speedNow(at).dot(normal), 0) : closing / (1 + mass * bump.yields);
				hardest = new Hit(wall, normal, coming, closing, Math.max(push, 0));
			}
		}
		return hardest;
	}

	/** Столкнулась ли конструкция с этим существом ещё в движке. Тогда свою долю импульса она отдала, и второй раз её вычитать нельзя. */
	private boolean met(Entity entity, @Nullable Construct wall) {
		return wall != null && (constructs instanceof ServerConstructs server ? server.flesh().meets(entity, wall) : Flesh.holds(entity) && Ride.host(entity) != wall);
	}

	/** Удар случился: конструкции — отдача, существу — урон. У клиента вместо этого о своём ударе говорят серверу. */
	protected void struck(Entity entity, Hit hit) {
		if (level instanceof ServerLevel server) {
			boolean met = met(entity, hit.wall);
			if (hit.wall != null && !met) {
				recoil(entity, hit.wall, hit.normal, hit.coming - hit.closing);
			}
			if (!met || hit.wall.carried()) {
				// остальное о силе удара знает движок, см. Wounds; а тем, что несут, не давят, а только бьют с размаху
				Blow.hurt(server, entity, hit.wall, hit.coming < hit.closing / 2, hit.closing, hit.push);
			}
		}
	}

	/**
	 * Игрок сказал, что его клиент видел удар. Попал ли корабль, решает тот, кто был под ударом: сервер видит корабль уже в другом месте и
	 * ранил бы даже увернувшихся. Но сильнее, чем могли удариться эта конструкция и этот игрок, удар быть не может.
	 */
	public void struck(ServerPlayer player, BlowPayload blow) {
		Entity entity = player.getRootVehicle();
		Construct wall = constructs.get(blow.body());
		Vec3 normal = blow.normal().normalize();
		if (entity != player && entity.getControllingPassenger() != player || !(blow.closing() > 0) || !(normal.lengthSqr() > 0.5) || blow.body() != 0 && wall == null) {
			return;
		}
		double rush = wall instanceof ServerConstruct construct ? construct.rush() : 0;
		if (wall != null && !wall.frame().in(entity.getBoundingBox()).intersects(wall.box().inflate(REACH + rush * TICKS))) {
			return;
		}
		Ride ride = Ride.now(entity);
		if (ride.struck == tick) {
			return;
		}
		ride.struck = tick;
		double closing = Math.min(blow.closing(), rush + player.getKnownMovement().length() + ride.drift.length() + SKIN), yields = 0;
		if (wall != null) {
			EngineWorld engine = constructs.engine();
			engine.questions().yields(wall.id, Pose.fixed(entity.getX()), Pose.fixed(entity.getY(0.5)), Pose.fixed(entity.getZ()), (float) normal.x, (float) normal.y, (float) normal.z);
			yields = engine.ask().getFloat();
			if (!met(entity, wall)) {
				recoil(entity, wall, normal, wall.speed(entity.position()).dot(normal) - closing);
			}
			if (!blow.flew() && constructs instanceof ServerConstructs server) {
				server.flesh().wounds().seen(entity);
			}
		}
		double push = closing / (1 + Weight.laden(entity) * yields);
		if (wall != null && push > TOSS && constructs instanceof ServerConstructs server) {
			server.flesh().knock(entity, wall.id);
		}
		// движок мог посчитать этот удар и сам: игра возьмёт из двух больший
		Blow.hurt((ServerLevel) level, entity, wall, blow.flew(), closing, push);
	}

	/** @param along скорость существа вдоль нормали до удара, блоков за тик */
	private void recoil(Entity entity, Construct wall, Vec3 normal, double along) {
		Orders orders = constructs.orders();
		if (orders != null) {
			Vec3 speed = normal.scale(along * TICKS);
			orders.tread(wall.id, Pose.fixed(entity.getX()), Pose.fixed(entity.getY(0.5)), Pose.fixed(entity.getZ()), (float) normal.x, (float) normal.y, (float) normal.z,
					(float) speed.x, (float) speed.y, (float) speed.z, Weight.laden(entity));
		}
	}

	/** Быстрая стена сбивает стоящего с ног, и дальше он летит перед ней сам; медленной он упирается ногами. */
	private void shove(Entity entity, Ride ride, Hit hit, boolean ground) {
		if (hit.wall == null || held(entity)) {
			return;
		}
		double speed = hit.after() * (ground && entity instanceof LivingEntity living ? 1 - living.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE) : 1);
		if (!ground || speed > TOSS) {
			// скорость вдоль нормали у него теперь одна, и вся она в том, куда его несёт
			Vec3 own = entity.getDeltaMovement();
			entity.setDeltaMovement(own.subtract(hit.normal.scale(own.dot(hit.normal))));
		}
		if (!ground) {
			// перенос отдал ему всю скорость стены, а лёгкая отлетела и сама
			ride.drift = ride.drift.subtract(hit.normal.scale(hit.closing - hit.push));
		} else if (speed > TOSS) {
			toss(entity, ride, ride.drift.add(hit.normal.scale(Math.max(speed - ride.drift.dot(hit.normal), 0))), speed);
		} else {
			lean(entity, hit.normal, hit.wall.id);
		}
	}

	/** Существо сбило с ног: дальше оно летит само, со скоростью {@code drift} от мира. {@code strength} — как сильно его ударило. */
	private static void toss(Entity entity, Ride ride, Vec3 drift, double strength) {
		ride.leave();
		ride.drift = drift;
		Vec3 own = entity.getDeltaMovement();
		entity.setDeltaMovement(own.x, Math.max(own.y, Math.min(strength, HOP)), own.z);
		entity.setOnGround(false);
		entity.needsSync = true;
	}

	/**
	 * Палуба под стоящим теперь движется на {@code now} за тик. Плавный ход ноги гасят, рывок — нет: то, что вдавило в палубу, для
	 * существа — падение на неё, а то, что вдоль неё, валит с ног.
	 *
	 * @return с какой скоростью его сорвало; {@code null} — устояло
	 */
	private @Nullable Vec3 jolt(Entity entity, Ride ride, Vec3 now) {
		Vec3 lag = ride.lag.add(ride.deck).subtract(now), up = new Vec3(ride.footing.normalX, ride.footing.normalY, ride.footing.normalZ);
		ride.deck = now;
		double into = Math.max(-lag.dot(up), 0), speed = lag.length();
		if (into > ride.brunt && into > HOLD) {
			Blow.slam(entity, ride, into);
		}
		ride.brunt = into > 0 ? Math.max(ride.brunt, into) : 0;
		ride.lag = speed <= GRIP ? Vec3.ZERO : lag.scale(1 - GRIP / speed);
		Vec3 along = lag.add(up.scale(into));
		return held(entity) || along.length() <= (entity.isShiftKeyDown() ? 2 * HOLD : HOLD) ? null : now.add(along);
	}

	/** Голова внутри блока конструкции: корабль лёг на существо и прижал его. Душит он не сразу. */
	public boolean smothered(Entity entity) {
		boolean inside = false, sure = false;
		for (Construct construct : constructs.near(Figure.room(entity.getBoundingBox()))) {
			if (buried(Figure.head(construct, entity, Vec3.ZERO))) {
				Vec3 behind = behind(entity, construct);
				inside = true;
				sure |= behind != null && (behind == Vec3.ZERO || buried(Figure.head(construct, entity, behind)));
			}
		}
		Ride ride = inside ? Ride.now(entity) : Ride.of(entity);
		if (ride == null) {
			return false;
		}
		ride.buried = inside ? ride.buried + 1 : 0;
		return sure && ride.buried > BREATH;
	}

	/**
	 * Кого ведёт игрок, тот стоит там, где был у него, а корабль игрок видит там, где на сервере он был чуть раньше. Суди его сервер по
	 * одному нынешнему месту, бегущий перед кораблём задыхался бы внутри корпуса и полз под днищем, которого у себя ещё не видит. Поэтому
	 * задел его корабль, только если задевал и тогда.
	 *
	 * @return на сколько тогда существо стояло от конструкции иначе, чем сейчас, в мире; {@code null} — уже не узнать
	 */
	private @Nullable Vec3 behind(Entity entity, Construct construct) {
		Entity root = entity.getRootVehicle();
		Ride ride = Ride.of(root);
		if (root.isLocalInstanceAuthoritative() || ride != null && ride.host == construct.id || !(construct instanceof ServerConstruct ship) || ship.rush() <= SLOW) {
			return Vec3.ZERO;
		}
		int ping = (root instanceof ServerPlayer ? root : root.getControllingPassenger()) instanceof ServerPlayer player ? player.connection.latency() / 50 : 0;
		Frame then = ship.past(BREATH + ping);
		return then == null ? null : Ride.moved(entity, entity.position(), then, ship.frame()).subtract(entity.position());
	}

	/** Так же игра судит о блоках мира. */
	private boolean buried(AABB head) {
		return BlockPos.betweenClosedStream(head).anyMatch(pos -> {
			BlockState state = level.getBlockState(pos);
			return !state.isAir() && state.isSuffocating(level, pos) && Shapes.joinIsNotEmpty(state.getCollisionShape(level, pos).move(pos), Shapes.create(head), BooleanOp.AND);
		});
	}

	/** Существо опустилось на землю мира, и ход посчитала сама игра. Если его при этом несло вверх или вниз, ударило иначе. */
	public void landed(Entity entity) {
		Ride ride = Ride.of(entity);
		if (ride != null && ride.drift.y != 0 && !ride.perched && own(entity)) {
			ride.lands(entity, 0);
		}
	}

	/** Существо сошло с того, что летит: лодку под ним разбило. Скорости у него никто не отнял, и дальше оно летит само. */
	public void alights(Entity entity, Entity vehicle) {
		Entity root = vehicle.getRootVehicle();
		if (Ride.resident(root)) {
			Construct ship = Ride.host(root);
			if (ship != null && !Yard.contains(entity.getX())) {
				// встал с сиденья: до палубы ему ещё полблока, и летит он их вместе с ней
				Ride.now(entity).leave();
				join(entity, ship);
			}
			return;
		}
		Ride from = Ride.of(root);
		if (from == null || from.onConstruct() || from.perched || still(from.drift)) {
			return;
		}
		Ride ride = Ride.now(entity);
		ride.leave();
		ride.host = from.host;
		ride.drift = from.drift;
		entity.setDeltaMovement(root.getDeltaMovement());
		entity.setOnGround(false);
		remember(entity, ride);
	}

	/**
	 * Под ногами у существа то, что движется вместе с кораблём, а для движка не блок: площадка лифта, лопасти мельницы. Пока оно стоит там — а звать это
	 * надо каждый тик, — корабль везёт и его. Звать можно и в гостях.
	 */
	public void perch(Entity entity, Construct deck) {
		if (!own(entity) || !rides(entity)) {
			return;
		}
		Ride ride = Ride.now(entity);
		boolean guest = Yard.contains(entity.getX());
		Vec3 pivot = Figure.pivot(entity), under = deck.speed(guest ? deck.toWorld(pivot) : pivot);
		if (ride.host != deck.id || tick - ride.rested > 1) {
			// встало только что, а скорость его отсчитана ещё от прежней опоры
			Vec3 change = ride.drift.subtract(under).multiply(1, 0, 1);
			ride.lands(entity, under.y);
			entity.setDeltaMovement(entity.getDeltaMovement().add(guest ? deck.frame().turnIn(change) : change));
		}
		ride.rested = tick;
		ride.host = deck.id;
		ride.drift = under;
		ride.footing.on = 0;
		ride.perched = true;
		remember(entity, ride);
	}

	/** Существо в воде этой конструкции. */
	void bathe(Entity entity, Construct construct) {
		if (rides(entity) || entity instanceof FishingHook) {
			Ride ride = Ride.now(entity);
			ride.bath = construct.id;
			riders.add(entity);
			if (entity instanceof FishingHook && own(entity)) {
				// вода тормозит его в этот же миг, и тормозить надо то, чем он быстрее неё
				ride.floats(entity, construct);
			}
		}
	}

	/** Куда теперь несёт того, кто не стоит на конструкции. */
	private void fly(Entity entity, Ride ride, @Nullable Construct host) {
		if (ride.perched && host != null) {
			ride.drift = host.speed(host.ridden(Figure.pivot(entity)));
			return;
		}
		Construct bath = constructs.get(ride.bath);
		if (bath != null) {
			ride.floats(entity, bath);
			return;
		}
		ride.surfaces();
		if (entity instanceof Projectile) {
			// поплавок вытащили: дальше он снова летит сам
			entity.setDeltaMovement(entity.getDeltaMovement().add(ride.drift));
			ride.leave();
			return;
		}
		boolean glides = entity instanceof LivingEntity living && living.isFallFlying();
		if (entity.onGround() || glides || entity.isInWater() || entity.isInLava()) {
			// сел на землю, упал в воду или раскрыл крылья: разгон становится его собственной скоростью
			ride.rebase(entity, Vec3.ZERO);
			ride.part();
			return;
		}
		Vec3 at = Figure.pivot(entity);
		if (host != null && (host.carriedBy(entity) && !held(entity) || !host.box().inflate(REACH).contains(host.before().in(at.x, at.y, at.z)))) {
			// того, кто сам её ведёт, она за собой не тянет: иначе оба улетели бы вслед за его взглядом
			host = null;
		}
		if (host == null) {
			ride.part();
			double keeps = entity instanceof Player player && player.getAbilities().flying ? 1 - AIR : 1 - Math.min(DRAG * ride.drift.length(), 1);
			ride.drift = ride.drift.scale(keeps);
		} else {
			ride.drift = ride.drift.lerp(host.speed(host.ridden(at)), held(entity) ? 1 : AIR);
		}
	}

	/** Держит ли его конструкция без опоры под ногами: на лестнице, во сне, в воздухе без тяготения, без своей воли. Остальных только обдувает. */
	private static boolean held(Entity entity) {
		return entity.isNoGravity() || entity instanceof LivingEntity living && (living.onClimbable() || living.isSleeping()) || entity instanceof Mob mob && mob.isNoAi();
	}

	private static boolean still(Vec3 drift) {
		return drift.lengthSqr() < STILL * STILL;
	}

	/** Едет ли оно ещё с кем-то или куда-то. */
	void remember(Entity entity, Ride ride) {
		if (ride.host != 0 || !still(ride.drift)) {
			riders.add(entity);
		} else {
			riders.remove(entity);
		}
		if (ride.host != ride.told && !level.isClientSide()) {
			changed.add(entity);
		}
	}

	/** Отдаёт тех, у кого сменилась конструкция: об этом пора сказать игрокам. */
	public List<Entity> changed() {
		if (changed.isEmpty()) {
			return List.of();
		}
		List<Entity> all = new ArrayList<>(changed.size());
		for (Entity entity : changed) {
			Ride ride = Ride.of(entity);
			if (!entity.isRemoved() && ride.host != ride.told) {
				ride.told = ride.host;
				all.add(entity);
			}
		}
		changed.clear();
		return all;
	}

	/** Место существа — во дворе, у его блоков: рамка, картина. */
	public static boolean stays(Entity entity) {
		return entity instanceof BlockAttachedEntity && !(entity instanceof LeashFenceKnotEntity) || entity.getType().is(STAYS);
	}

	/**
	 * Двор — место блоков. Что бы ни родилось у них — выпавший предмет, стрела из раздатчика, вагонетка, — оно выходит в мир, туда, где
	 * этот блок видно, и летит, куда летело.
	 */
	public void release(Entity entity) {
		if (!Yard.contains(entity.getX()) || stays(entity) || entity.isPassenger() || Visit.of(entity) != null) {
			return;
		}
		Construct construct = constructs.at(entity.getBlockX(), entity.getBlockZ());
		if (construct == null) {
			return;
		}
		if (entity instanceof ServerPlayer player) {
			Vec3 at = construct.toWorld(entity.position());
			player.connection.teleport(at.x, at.y, at.z, player.getYRot(), player.getXRot());
			return;
		}
		BlockPos zero = construct.zero;
		Vec3 velocity = construct.frame().turnOut(entity.getDeltaMovement());
		Ride.shift(entity, Frame.at(zero.getX(), zero.getY(), zero.getZ()), construct.frame());
		entity.setDeltaMovement(velocity);
		entity.setOldPosAndRot();
	}

	/** Существо появилось на конструкции или рядом: оно уже движется вместе с ней. */
	public void born(Entity entity) {
		if (constructs.isEmpty() || Ride.of(entity) != null) {
			return;
		}
		if (entity instanceof BlockAttachedEntity attached) {
			Construct construct = Attached.onShip(entity) ? Constructs.at(level, attached.getPos()) : null;
			if (construct != null) {
				join(entity, construct);
			}
			return;
		}
		Vec3 at = entity.position();
		for (Construct construct : constructs.near(entity.getBoundingBox().inflate(1))) {
			if (construct.box().inflate(1).contains(construct.frame().in(at.x, at.y, at.z))) {
				join(entity, construct);
				return;
			}
		}
	}

	/** Существо переставили: с какой конструкцией оно теперь, решает место. */
	public void placed(Entity entity) {
		Ride ride = Ride.of(entity);
		Construct host = ride == null ? null : constructs.get(ride.host);
		Vec3 at = entity.position();
		if (host != null && host.box().inflate(REACH).contains(host.frame().in(at.x, at.y, at.z))) {
			return;
		}
		for (Construct construct : constructs.near(entity.getBoundingBox().inflate(1))) {
			if (construct.box().inflate(1).contains(construct.frame().in(at.x, at.y, at.z))) {
				join(entity, construct);
				return;
			}
		}
		if (ride != null) {
			ride.leave();
			remember(entity, ride);
		}
	}

	/** Стрела застряла в блоке, узел завязан на заборе: в мире — сами по себе, на конструкции — вместе с ней. */
	public void stick(Entity entity, @Nullable Construct construct) {
		if (construct != null) {
			join(entity, construct);
		} else {
			leave(entity);
		}
	}

	/**
	 * Существо появилось на корабле уже стоя — с диска. Что под ногами, оно не помнит, а сделать свой первый шаг может не скоро: мир
	 * вокруг ещё замер или у него нет воли. Стоит ли оно на палубе, видно, если опустить его чуть-чуть.
	 */
	void board(Entity entity, Construct construct) {
		join(entity, construct);
		EngineWorld engine = constructs.engine();
		if (engine == null || !rides(entity) || stuck(entity)) {
			return;
		}
		Ride ride = Ride.now(entity);
		describe(entity, ride);
		gather(entity, entity.getBoundingBox().inflate(SKIN));
		through.clear();
		engine.questions().walk(walker, 0, -PROBE, 0, Pose.fixed(baseX), Pose.fixed(baseY), Pose.fixed(baseZ), solids, through);
		tread.read(engine.ask());
		if (tread.footing.on == 2 && tread.footing.body == construct.id) {
			ride.footing(tread.footing);
			Ride.copy(tread.spine, ride.spine);
			ride.deck = construct.speedNow(Figure.pivot(entity));
		} else {
			// палубы под ногами нет, а оно стоит — значит, на том, кто едет рядом
			ride.perched = entity.onGround();
		}
	}

	/** Существо переступило на другое место той же палубы, минуя ход, — встало с кровати: прежний блок ему уже не опора. */
	void stepped(Entity entity, Construct construct) {
		Ride ride = Ride.of(entity);
		if (ride != null && ride.host == construct.id && ride.onConstruct()) {
			board(entity, construct);
		}
	}

	/** Больше оно ни с кем не едет. */
	void leave(Entity entity) {
		Ride ride = Ride.of(entity);
		if (ride != null) {
			ride.leave();
			remember(entity, ride);
		}
	}

	/** Блок под стрелой исчез: дальше она летит сама, со скоростью конструкции. */
	public void slip(Entity entity) {
		Ride ride = Ride.of(entity);
		Construct host = ride == null ? null : constructs.get(ride.host);
		if (host != null) {
			entity.setDeltaMovement(entity.getDeltaMovement().add(host.speed(Figure.pivot(entity))));
			leave(entity);
		}
	}

	/**
	 * От конструкции отвалился кусок: кто держался за него, тот дальше едет с ним. Игрока и лодку под ним пересадит его клиент, а
	 * остальных у клиента — сервер. Клетки и поза у куска прежние, поэтому меняется только номер.
	 */
	public void part(Construct whole, Construct piece) {
		for (Entity entity : List.copyOf(riders)) {
			Ride ride = Ride.of(entity);
			if (ride == null || ride.host != whole.id || !own(entity) || !parts(entity, ride, whole, piece)) {
				continue;
			}
			ride.host = piece.id;
			if (ride.footing.body == whole.id) {
				ride.footing.body = piece.id;
			}
			if (ride.spine.body == whole.id) {
				ride.spine.body = piece.id;
			}
			remember(entity, ride);
		}
	}

	/** На куске ли осталось то, за что оно держалось: блок под ногами, а у того, кто в воздухе или в стене, — ближайший. */
	private boolean parts(Entity entity, Ride ride, Construct whole, Construct piece) {
		if (ride.onConstruct() && ride.footing.body == whole.id) {
			Footing on = ride.footing;
			if (!level.getBlockState(whole.zero.offset(on.blockX, on.blockY, on.blockZ)).isAir()) {
				return false;
			}
			if (!level.getBlockState(piece.zero.offset(on.blockX, on.blockY, on.blockZ)).isAir()) {
				return true;
			}
		}
		Vec3 at = Figure.pivot(entity), local = whole.frame().in(at.x, at.y, at.z);
		return away(piece, local) < away(whole, local);
	}

	/** Квадрат расстояния от места на конструкции до середины её ближайшего блока. */
	private double away(Construct construct, Vec3 local) {
		BlockPos here = construct.zero.offset(BlockPos.containing(local));
		Vec3 point = local.add(construct.zero.getX(), construct.zero.getY(), construct.zero.getZ());
		int reach = (int) REACH;
		double nearest = Double.MAX_VALUE;
		for (BlockPos pos : BlockPos.withinManhattan(here, reach, reach, reach)) {
			double distance = pos.distToCenterSqr(point);
			if (distance < nearest && !level.getBlockState(pos).isAir()) {
				nearest = distance;
			}
		}
		return nearest;
	}

	/** Конструкция стала блоками мира в позе {@code goal}: кто на ней стоял, тот стоит на них. */
	public void land(Construct construct, Frame goal) {
		for (Entity entity : List.copyOf(riders)) {
			Ride ride = Ride.of(entity);
			if (ride != null && ride.host == construct.id) {
				Ride.shift(entity, construct.frame(), goal);
				// ступни, утонувшие в блоке хоть на волос, проваливаются сквозь него
				entity.setPos(entity.getX(), entity.getY() + Figure.LIFT, entity.getZ());
				leave(entity);
			}
		}
	}

	/** Конструкция стала частью другой, и все, кто на ней, теперь на той. */
	public void move(Construct construct, Frame goal, Construct host) {
		List<Entity> aboard = List.copyOf(riders).stream().filter(entity -> Ride.of(entity) instanceof Ride ride && ride.host == construct.id).toList();
		land(construct, goal);
		aboard.forEach(entity -> join(entity, host));
	}

	/** Дальше существо движется вместе с этой конструкцией. Снаряду достаётся её скорость: он летит сам. */
	public void join(Entity entity, Construct construct) {
		Vec3 drift = construct.speed(Figure.pivot(entity));
		if (entity instanceof Projectile && !stuck(entity)) {
			entity.setDeltaMovement(entity.getDeltaMovement().add(drift));
			return;
		}
		Ride ride = Ride.now(entity);
		ride.host = construct.id;
		ride.drift = drift;
		remember(entity, ride);
	}

	/** Вагонетка встала на рельсы корабля или, если {@code null}, мира. В мире она едет так же, как ехала, а скорость её теперь — от рельсов. */
	void rail(Entity cart, @Nullable Construct ship) {
		Ride ride = ship == null ? Ride.of(cart) : Ride.now(cart);
		if (ride == null || ship == null && ride.host == 0 && ride.drift == Vec3.ZERO) {
			return;
		}
		Vec3 at = Figure.pivot(cart);
		ride.rebase(cart, ship == null ? Vec3.ZERO : ship.speed(at));
		ride.leave();
		if (ship != null) {
			ride.host = ship.id;
			ride.railed = true;
			ride.drift = ship.speed(at);
			ride.deck = ship.speedNow(at);
		}
		remember(cart, ride);
	}

	// что сказал сервер

	/**
	 * Сервер назвал конструкцию, с которой едет существо: от неё отсчитаны места в его следующих пакетах.
	 *
	 * @param fresh существо только что появилось и стоит там, где его видит сервер
	 */
	public void told(Entity entity, long id, boolean fresh) {
		Ride ride = Ride.now(entity);
		Construct was = constructs.get(ride.told), now = constructs.get(id);
		ride.told = id;
		if (fresh) {
			// место у него пока по словам сервера, даже если дальше поведёт его сам игрок: в эту лодку он мог сесть раньше, чем она появилась
			if (now != null && Attached.onShip(entity)) {
				// узел знает свой забор и сам встаёт у него
				BlockPos fence = ((BlockAttachedEntity) entity).getPos();
				entity.setPos(fence.getX(), fence.getY(), fence.getZ());
			} else if (now != null) {
				Ride.shift(entity, now.known(), now.frame());
				entity.getPassengers().forEach(entity::positionRider);
			}
			follow(entity, ride);
			return;
		}
		if (waits(entity)) {
			// игрок только появляется, и место его уже отсчитано от этой конструкции
			follow(entity, ride);
			return;
		}
		if (entity.isLocalInstanceAuthoritative()) {
			return;
		}
		if (was != null) {
			Ride.aim(entity, was.frame(), was.known());
		}
		if (now != null) {
			Ride.aim(entity, now.known(), now.frame());
		}
		if (!own(entity)) {
			follow(entity, ride);
		}
	}

	/** Игрока перенесли на конструкцию, когда она была в позе {@code then}, а увидел он её только что: за это время она ушла, и он с ней. */
	public void board(Entity entity, Construct construct, Frame then) {
		Ride ride = Ride.now(entity);
		Ride.shift(entity, then, construct.frame());
		ride.told = construct.id;
		follow(entity, ride);
	}

	/** Сервер переставил существо: дальше оно едет с той конструкцией, которую он назвал. */
	public void follow(Entity entity) {
		Ride ride = Ride.of(entity);
		if (ride != null && ride.host != ride.told) {
			follow(entity, ride);
		}
	}

	private void follow(Entity entity, Ride ride) {
		Construct now = constructs.get(ride.told);
		ride.leave();
		ride.host = ride.told;
		ride.unsure = true;
		ride.drift = now == null ? Vec3.ZERO : now.speed(Figure.pivot(entity));
		remember(entity, ride);
	}

	// что достаётся конструкции

	/** Существо упёрлось в стену: давит на неё, пока идёт. */
	private void lean(Entity entity, Vec3 normal, long body) {
		Orders orders = constructs.orders();
		if (orders != null && Math.abs(normal.y) < 0.7) {
			float force = Weight.of(entity) * GRAVITY * PUSH;
			AABB box = entity.getBoundingBox();
			orders.push(body, (float) -normal.x * force, (float) -normal.y * force, (float) -normal.z * force,
					Pose.fixed(entity.getX()), Pose.fixed((box.minY + box.maxY) / 2), Pose.fixed(entity.getZ()));
		}
	}

	/**
	 * Поводок тянет обоих: привязанного — к узлу, а корабль — к привязанному. Лёгкий корабль тяжёлому зверю уступает, но дальше самого
	 * зверя не отлетит.
	 *
	 * @param pull на сколько сменилась скорость привязанного
	 */
	public void tug(Entity tied, Entity holder, Vec3 pull) {
		Orders orders = constructs.orders();
		if (orders == null || !(holder instanceof LeashFenceKnotEntity) || !(Ride.host(holder) instanceof ServerConstruct ship) || Ride.host(tied) == ship || !ship.embodied()) {
			return;
		}
		double impulse = Math.min(Weight.of(tied) * GRAVITY / FALLING, ship.mass()) * TICKS;
		orders.strike(ship.id, (float) (-pull.x * impulse), (float) (-pull.y * impulse), (float) (-pull.z * impulse),
				Pose.fixed(holder.getX()), Pose.fixed(holder.getY()), Pose.fixed(holder.getZ()));
	}

	/** Прыжок отталкивает палубу вниз, приземление бьёт по ней. */
	private void press(Entity entity, Ride ride, Vec3 motion, boolean own) {
		Orders orders = constructs.orders();
		if (orders == null) {
			return;
		}
		Footing on = tread.footing;
		float scale = TICKS * GRAVITY / FALLING;
		if (on.on == 2 && !ride.onConstruct()) {
			// место игрока отсчитано от палубы и у неё обрезано: скорость удара помнит его прошлый шаг
			Vec3 under = new Vec3(tread.driftX, tread.driftY, tread.driftZ);
			Vec3 hit = own ? motion.add(ride.drift).subtract(under) : new Vec3(motion.x, Math.min(motion.y, entity.getKnownMovement().y), motion.z);
			// разгон самой опоры движок знает и вычтет: к весу приводится только удар
			Vec3 speed = under.scale(TICKS).add(hit.scale(scale));
			orders.tread(on.body, tread.feetX, tread.feetY, tread.feetZ, on.normalX, on.normalY, on.normalZ, (float) speed.x, (float) speed.y, (float) speed.z, Weight.of(entity));
		} else if (ride.onConstruct() && on.on != 2 && motion.y > 0) {
			AABB box = entity.getBoundingBox();
			orders.strike(ride.footing.body, 0, (float) -motion.y * scale * Weight.of(entity), 0, middleX(box), Pose.fixed(box.minY), middleZ(box));
		}
	}

	/** Конец тика: стоящие и плавающие в её воде давят весом. Под прежним весом спящая конструкция спит и дальше: движок помнит его. */
	public void weigh(Orders orders, Flesh flesh) {
		for (Entity entity : riders) {
			Ride ride = Ride.of(entity);
			Construct host = ride == null ? null : constructs.get(ride.onConstruct() ? ride.footing.body : ride.perched || ride.railed ? ride.host : ride.bath);
			if (host == null || entity.isRemoved()) {
				continue;
			}
			// и тем, что лежит на них самих
			orders.push(host.id, 0, -Weight.laden(entity) * GRAVITY + (float) flesh.load(entity).y, 0, Pose.fixed(entity.getX()), Pose.fixed(entity.getY()), Pose.fixed(entity.getZ()));
		}
	}

	// что нужно игре

	/** Свободно ли это место от блоков конструкций. Блоки мира игра проверяет сама, а в чужом для нас мире конструкций нет. */
	public static boolean free(Level level, @Nullable Entity entity, AABB box) {
		Walking walking = Constructs.of(level).walking();
		return walking == null || (entity == null ? walking.fits(box) : walking.fits(entity, box));
	}

	/** Уместится ли существо в этой коробке мира, не задев блоков конструкций. Для каждой оно встаёт прямо в её осях, а форму блоков называет игра. */
	public boolean fits(Entity entity, AABB box) {
		return fits(entity, box, null);
	}

	private boolean fits(Entity entity, AABB box, @Nullable Construct except) {
		for (Construct construct : constructs.near(Figure.room(box))) {
			if (construct != except && !fits(entity, box, construct, Vec3.ZERO)) {
				Vec3 behind = behind(entity, construct);
				if (behind != null && (behind == Vec3.ZERO || !fits(entity, box, construct, behind))) {
					return false;
				}
			}
		}
		return true;
	}

	private boolean fits(Entity entity, AABB box, Construct construct, Vec3 aside) {
		return level.noBlockCollision(entity, Figure.of(construct, box.move(aside), Figure.up(construct, entity)).deflate(Figure.GRAZE));
	}

	/**
	 * Пусто ли рядом с палубой, у гостя которой под ногами кончились её блоки: там может быть причал, лодка или борт другого корабля.
	 *
	 * @param yard коробка двора, в которой блоков самой палубы нет
	 */
	public boolean overboard(Entity guest, Construct deck, AABB yard) {
		AABB box = AABB.ofSize(deck.toWorld(yard.getCenter()), yard.getXsize(), yard.getYsize(), yard.getZsize());
		for (VoxelShape shape : level.getPreMoveCollisions(guest, box, new Vec3(0, box.maxY, 0))) {
			if (!shape.isEmpty()) {
				return false;
			}
		}
		return fits(guest, box, deck);
	}

	/**
	 * Среди чьих блоков существо: своего корабля или того, что рядом.
	 *
	 * @param reach насколько близко должен быть блок; меньше нуля — насколько глубоко
	 */
	public @Nullable Construct among(Entity entity, double reach) {
		Construct host = Ride.host(entity);
		if (host != null && touches(host, entity, reach)) {
			return host;
		}
		for (Construct construct : constructs.near(Figure.room(entity.getBoundingBox()).inflate(Math.max(reach, 0)))) {
			if (construct != host && touches(construct, entity, reach)) {
				return construct;
			}
		}
		return null;
	}

	private boolean touches(Construct construct, Entity entity, double reach) {
		return !level.noBlockCollision(entity, Figure.of(construct, entity).inflate(reach));
	}

	/**
	 * Выросшему игра ищет место вокруг его прежней середины, среди блоков мира. Палубы там не видно, и телёнок, став коровой, оказался
	 * бы ногами под ней. Поэтому место ищется там, где он стоит, а если его там заняли чужие блоки — ещё раз, среди них.
	 */
	public boolean grow(Entity entity, BooleanSupplier search) {
		Vec3 before = entity.position();
		Construct host = Ride.host(entity);
		boolean found = grow(entity, host, search);
		if (level.noBlockCollision(entity, entity.getBoundingBox())) {
			return found;
		}
		Construct hull = host == null ? among(entity, -Figure.GRAZE) : null;
		if (hull == host) {
			return found;
		}
		Vec3 first = entity.position();
		entity.setPos(before);
		found |= grow(entity, hull, search);
		if (!level.noBlockCollision(entity, entity.getBoundingBox())) {
			entity.setPos(first);
		}
		return found;
	}

	private static boolean grow(Entity entity, @Nullable Construct among, BooleanSupplier search) {
		if (among != null && Figure.up(among, entity) != Direction.UP) {
			// в опрокинутом корабле оно лежит, и тело вытянулось вдоль стены: двигать нечего
			return true;
		}
		try (Visit visit = Visit.stand(entity, among)) {
			return search.getAsBoolean();
		}
	}

	/** Делает что-то среди блоков той конструкции, в которых существо застряло; не застряло — среди блоков мира. */
	public static void unstick(Entity entity, Runnable action) {
		Walking walking = Constructs.of(entity.level()).walking();
		try (Visit visit = Visit.stand(entity, walking == null ? null : walking.among(entity, -Figure.GRAZE))) {
			action.run();
		}
	}

	/** Нет ли в этой коробке мира блоков конструкций. */
	public boolean fits(AABB box) {
		EngineWorld engine = constructs.touches(box) ? constructs.engine() : null;
		if (engine == null) {
			return true;
		}
		engine.questions().fits(Pose.fixed(box.minX), Pose.fixed(box.minY), Pose.fixed(box.minZ), Pose.fixed(box.maxX), Pose.fixed(box.maxY), Pose.fixed(box.maxZ));
		return engine.ask().get() != 0;
	}

	/** Скорость, с которой существо несёт опора, блоков за тик сервера. */
	public static Vec3 drift(Entity entity) {
		Construct seat = Ride.seat(entity);
		Ride ride = Ride.of(entity.getRootVehicle());
		return seat != null ? seat.speed(Figure.pivot(entity)) : ride == null ? Vec3.ZERO : ride.drift;
	}
}
