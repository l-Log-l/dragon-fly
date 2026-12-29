package dev.dragonfly.construct;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.dragonfly.api.physics.Joint;
import dev.dragonfly.api.physics.Loss;
import dev.dragonfly.api.physics.Motor;
import dev.dragonfly.api.physics.Way;
import dev.dragonfly.engine.EngineWorld;
import dev.dragonfly.engine.protocol.JointView;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.engine.protocol.Pose;
import java.nio.ByteBuffer;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.Vec3i;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.jspecify.annotations.Nullable;

/** Шарнир. */
public final class ServerJoint extends Link implements Joint {
	private static final Codec<Way> WAY = Names.codec(Way.values());

	/** Какой он: от этого зависит, какие у него бывают ходы и надо ли их называть. */
	enum Kind {
		WELD, HINGE, SLIDER, BALL, CUSTOM;

		/** Ход, который не назвали: он должен быть один. */
		Way only(Map<Way, Span> ways) {
			if (this == WELD) {
				throw new IllegalStateException("Сварка никуда не движется");
			}
			if (ways.size() != 1) {
				throw new IllegalStateException(ways.isEmpty() ? "Здесь всё заперто: сначала отпустите ход, free(Way…)" : "Ходов здесь несколько, скажите, какой: " + ways.keySet());
			}
			return ways.keySet().iterator().next();
		}

		/** Ход, который назвали. */
		Way named(Way way) {
			switch (this) {
				case WELD -> throw new IllegalStateException("Сварка никуда не движется, и хода " + way + " у неё нет");
				case HINGE, SLIDER -> throw new IllegalStateException("У петли и у ползуна ход один — по их оси, и называть его не надо: " + way);
				case BALL -> {
					if (!way.turns()) {
						throw new IllegalStateException("Шар только поворачивается, а сдвинуться не может: " + way);
					}
				}
				case CUSTOM -> {
				}
			}
			return way;
		}
	}

	/** Докуда пускает ход, в блоках или градусах. Бесконечность — предела с этой стороны нет. */
	record Span(double low, double high) {
		static final Span FREE = new Span(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY);
		static final Codec<Span> CODEC = RecordCodecBuilder.create(i -> i.group(
				Codec.DOUBLE.optionalFieldOf("low", FREE.low).forGetter(Span::low),
				Codec.DOUBLE.optionalFieldOf("high", FREE.high).forGetter(Span::high)
		).apply(i, Span::new));
		/** Дальше этого, блоков или радиан, для движка всё равно что бесконечность. */
		private static final double FAR = 1e6;

		void order(Orders orders, long joint, Way way) {
			if (!equals(FREE)) {
				orders.limit(joint, way.ordinal(), engine(low, way), engine(high, way));
			}
		}

		private static float engine(double at, Way way) {
			return (float) Math.clamp(way.turns() ? Math.toRadians(at) : at, -FAR, FAR);
		}
	}

	static final Codec<ServerJoint> CODEC = RecordCodecBuilder.create(i -> i.group(
			UUIDUtil.CODEC.fieldOf("uuid").forGetter(ServerJoint::uuid),
			Names.codec(Kind.values()).fieldOf("kind").forGetter(joint -> joint.kind),
			Anchor.CODEC.fieldOf("a").forGetter(joint -> joint.a),
			Anchor.CODEC.fieldOf("b").forGetter(joint -> joint.b),
			Codec.unboundedMap(WAY, Span.CODEC).optionalFieldOf("ways", Map.of()).forGetter(joint -> joint.ways),
			Codec.unboundedMap(WAY, Servo.CODEC).optionalFieldOf("motors", Map.of()).forGetter(joint -> joint.motors),
			Codec.FLOAT.optionalFieldOf("force", Float.MAX_VALUE).forGetter(joint -> joint.mostForce),
			Codec.FLOAT.optionalFieldOf("torque", Float.MAX_VALUE).forGetter(joint -> joint.mostTorque),
			Codec.BOOL.optionalFieldOf("collide").forGetter(joint -> joint.collide),
			Codec.FLOAT.listOf(6, 6).optionalFieldOf("place", List.of(0f, 0f, 0f, 0f, 0f, 0f)).forGetter(ServerJoint::place)
	).apply(i, ServerJoint::new));

	private final Kind kind;
	/** Незапертые ходы. */
	private final Map<Way, Span> ways = new EnumMap<>(Way.class);
	private final Map<Way, Servo> motors = new EnumMap<>(Way.class);
	/** Прочность, Н и Н·м. */
	private final float mostForce, mostTorque;
	/** Сталкиваются ли половины; пусто — смотря что это. */
	private final Optional<Boolean> collide;
	/** Не записывать на диск: его ведёт мод и заведёт заново сам. */
	boolean passing;

	/** На столько коробка севшей конструкции шире её самой, блоков: чтобы и вплотную к борту деталь его не задевала. */
	private static final double HEM = 0.125;

	private final JointView view = new JointView();
	/** После какого шага движок отвечал в последний раз. */
	private long asked = -1;

	ServerJoint(UUID uuid, Kind kind, Anchor a, Anchor b, Map<Way, Span> ways, Map<Way, Servo> motors, float mostForce, float mostTorque, Optional<Boolean> collide, List<Float> place) {
		super(uuid, a, b);
		this.kind = kind;
		this.ways.putAll(ways);
		this.motors.putAll(motors);
		this.mostForce = mostForce;
		this.mostTorque = mostTorque;
		this.collide = collide;
		view.shiftX = place.get(0);
		view.shiftY = place.get(1);
		view.shiftZ = place.get(2);
		view.swingX = place.get(3);
		view.swingY = place.get(4);
		view.swingZ = place.get(5);
	}

	public static @Nullable Joint get(ServerLevel level, UUID uuid) {
		return ServerConstructs.of(level).links().get(uuid) instanceof ServerJoint joint ? joint : null;
	}

	public static List<Joint> at(ServerLevel level, BlockPos pos) {
		return joints(ServerConstructs.of(level).links().at(pos));
	}

	public static List<Joint> of(dev.dragonfly.api.Construct construct) {
		if (!(construct instanceof ServerConstruct one)) {
			throw new IllegalArgumentException("О соединениях знает только сервер: проверьте level.isClientSide()");
		}
		return joints(ServerConstructs.of(one.level()).links().of(one.plot));
	}

	private static List<Joint> joints(List<Link> links) {
		return links.stream().filter(ServerJoint.class::isInstance).<Joint>map(link -> (ServerJoint) link).toList();
	}

	// движок

	@Override
	void put(Orders orders, @Nullable ServerConstruct one, @Nullable ServerConstruct two) {
		Pose from = a.pose(one == null ? Vec3i.ZERO : one.zero), to = b.pose(two == null ? Vec3i.ZERO : two.zero);
		int loose = 0;
		for (Way way : ways.keySet()) {
			loose |= 1 << way.ordinal();
		}
		List<Way> turning = ways.keySet().stream().filter(Way::turns).toList();
		Anchor ground = one == null ? a : two == null ? b : null;
		// в полёте половины друг друга не замечали. Одна села — для другой ничего не меняется: сквозь севшую она проходит, а землёй вокруг держится
		BoundingBox ship = ground == null || collide.orElse(false) ? null : ground.ship();
		orders.joint(handle, one == null ? 0 : one.id, from.x(), from.y(), from.z(), from.turnX(), from.turnY(), from.turnZ(), from.turnW(),
				two == null ? 0 : two.id, to.x(), to.y(), to.z(), to.turnX(), to.turnY(), to.turnZ(), to.turnW(),
				loose, ship != null || collide.orElse(ground != null), turning.size() == 1 ? place().get(turning.getFirst().ordinal()) : 0);
		if (ship != null) {
			orders.clear(handle, Pose.fixed(ship.minX() - HEM), Pose.fixed(ship.minY() - HEM), Pose.fixed(ship.minZ() - HEM),
					Pose.fixed(ship.maxX() + 1 + HEM), Pose.fixed(ship.maxY() + 1 + HEM), Pose.fixed(ship.maxZ() + 1 + HEM));
		}
		ways.forEach((way, span) -> span.order(orders, handle, way));
		motors.forEach((way, motor) -> motor.order(orders, handle, way));
		if (mostForce < Float.MAX_VALUE || mostTorque < Float.MAX_VALUE) {
			orders.strength(handle, mostForce, mostTorque);
		}
		asked = -1;
	}

	@Override
	void cut(Orders orders) {
		orders.detach(handle);
	}

	@Override
	void look(EngineWorld engine) {
		engine.questions().joint(handle);
		ByteBuffer answer = engine.ask();
		// шаг мог и сломать его, а отчёт об этом ещё впереди
		if (answer.get() != 0) {
			view.read(answer);
		}
	}

	/** То же, но не чаще раза за шаг: между шагами ничего не сдвинется. */
	private void refresh() {
		EngineWorld engine = links.engine();
		if (handle != 0 && engine != null && asked != links.steps()) {
			look(engine);
			asked = links.steps();
		}
	}

	/** Где второй конец относительно первого: блоков и радиан. */
	private List<Float> place() {
		return List.of(view.shiftX, view.shiftY, view.shiftZ, view.swingX, view.swingY, view.swingZ);
	}

	@Override
	void farewell(Loss why) {
		GONE.invoker().gone(this, why);
	}

	// что видят моды

	@Override
	public UUID uuid() {
		return uuid;
	}

	@Override
	public ServerLevel level() {
		return links.level;
	}

	@Override
	public boolean exists() {
		return !gone;
	}

	@Override
	public boolean works() {
		return handle != 0;
	}

	@Override
	public Spot a() {
		return a.spot();
	}

	@Override
	public Spot b() {
		return b.spot();
	}

	@Override
	public double position() {
		return at(kind.only(ways));
	}

	@Override
	public double position(Way way) {
		return at(kind.named(way));
	}

	private double at(Way way) {
		refresh();
		float at = place().get(way.ordinal());
		return way.turns() ? Math.toDegrees(at) : at;
	}

	@Override
	public double force() {
		refresh();
		return handle == 0 ? 0 : Math.sqrt((double) view.forceX * view.forceX + (double) view.forceY * view.forceY + (double) view.forceZ * view.forceZ);
	}

	@Override
	public double torque() {
		refresh();
		return handle == 0 ? 0 : Math.sqrt((double) view.torqueX * view.torqueX + (double) view.torqueY * view.torqueY + (double) view.torqueZ * view.torqueZ);
	}

	@Override
	public void motor(Motor motor) {
		drive(kind.only(ways), (Servo) motor);
	}

	@Override
	public void motor(Way way, Motor motor) {
		if (!ways.containsKey(kind.named(way))) {
			throw new IllegalStateException("Ход " + way + " заперт. Отпустить его можно было, когда соединяли: free, range или motor");
		}
		drive(way, (Servo) motor);
	}

	private void drive(Way way, Servo motor) {
		// любой приказ шарниру будит обе половины, поэтому о том, что и так известно, движку не говорят
		if (gone || motors.getOrDefault(way, Servo.OFF).equals(motor)) {
			return;
		}
		motors.put(way, motor);
		links.save();
		if (handle != 0) {
			motor.order(links.orders(), handle, way);
		}
	}

	@Override
	public void remove() {
		if (!gone) {
			links.engine();
			links.lose(this, Loss.REMOVED);
			links.farewell();
		}
	}

	@Override
	public String toString() {
		return "Joint[" + uuid + ", " + kind + " " + a.at() + " — " + b.at() + "]";
	}
}
