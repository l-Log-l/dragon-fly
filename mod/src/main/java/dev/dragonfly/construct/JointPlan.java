package dev.dragonfly.construct;

import dev.dragonfly.api.physics.Hook;
import dev.dragonfly.api.physics.Joint;
import dev.dragonfly.api.physics.Motor;
import dev.dragonfly.api.physics.Way;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.jspecify.annotations.Nullable;

/** Шарнир, который только задумали. */
public final class JointPlan implements Joint.Plan {
	private static final Quaterniondc STRAIGHT = new Quaterniond();

	private final ServerJoint.Kind kind;
	private final Spot a, b;
	/** Как оси шарнира повёрнуты относительно осей того места, где первый крючок: у петли и ползуна ход — вдоль их x. */
	private final Quaterniondc axes;
	private final Map<Way, ServerJoint.Span> ways = new EnumMap<>(Way.class);
	private final Map<Way, Servo> motors = new EnumMap<>(Way.class);
	private float force = Float.MAX_VALUE, torque = Float.MAX_VALUE;
	private Optional<Boolean> collide = Optional.empty();
	/** Оси, которые каждая половина назвала сама; {@code null} — нуль там, где всё стоит сейчас. */
	private Quaterniondc @Nullable [] own;
	private boolean passing;

	private JointPlan(ServerJoint.Kind kind, Hook a, Hook b, Quaterniondc axes, Way... loose) {
		this.kind = kind;
		this.a = (Spot) a;
		this.b = (Spot) b;
		this.axes = axes;
		if (this.a.pos() == null && this.b.pos() == null) {
			throw new IllegalArgumentException("Оба конца — в воздухе: хотя бы один должен держаться за блок");
		}
		for (Way way : loose) {
			ways.put(way, ServerJoint.Span.FREE);
		}
	}

	public static JointPlan weld(Hook a, Hook b) {
		return new JointPlan(ServerJoint.Kind.WELD, a, b, STRAIGHT);
	}

	public static JointPlan hinge(Hook a, Hook b, Vec3 axis) {
		return new JointPlan(ServerJoint.Kind.HINGE, a, b, along(axis), Way.TURN_X);
	}

	public static JointPlan slider(Hook a, Hook b, Vec3 axis) {
		return new JointPlan(ServerJoint.Kind.SLIDER, a, b, along(axis), Way.X);
	}

	public static JointPlan ball(Hook a, Hook b) {
		return new JointPlan(ServerJoint.Kind.BALL, a, b, STRAIGHT, Way.TURN_X, Way.TURN_Y, Way.TURN_Z);
	}

	public static JointPlan custom(Hook a, Hook b) {
		return new JointPlan(ServerJoint.Kind.CUSTOM, a, b, STRAIGHT);
	}

	/** Поворот, после которого x смотрит вдоль этой оси. */
	private static Quaterniondc along(Vec3 axis) {
		Vec3 way = Numbers.finite(axis, "ось").normalize();
		if (way.equals(Vec3.ZERO)) {
			throw new IllegalArgumentException("У оси нет направления: " + axis);
		}
		return new Quaterniond().rotationTo(1, 0, 0, way.x, way.y, way.z);
	}

	@Override
	public JointPlan free(Way... ways) {
		for (Way way : ways) {
			this.ways.put(kind.named(way), ServerJoint.Span.FREE);
		}
		return this;
	}

	@Override
	public JointPlan range(double low, double high) {
		return between(kind.only(ways), low, high);
	}

	@Override
	public JointPlan range(Way way, double low, double high) {
		return between(kind.named(way), low, high);
	}

	private JointPlan between(Way way, double low, double high) {
		if (!(low <= high)) {
			throw new IllegalArgumentException("Нижний предел должен быть не выше верхнего: от " + low + " до " + high);
		}
		ways.put(way, new ServerJoint.Span(low, high));
		return this;
	}

	@Override
	public JointPlan motor(Motor motor) {
		motors.put(kind.only(ways), (Servo) motor);
		return this;
	}

	@Override
	public JointPlan motor(Way way, Motor motor) {
		ways.putIfAbsent(kind.named(way), ServerJoint.Span.FREE);
		motors.put(way, (Servo) motor);
		return this;
	}

	@Override
	public JointPlan strength(double most) {
		return strength(most, most);
	}

	@Override
	public JointPlan strength(double force, double torque) {
		this.force = Numbers.most(force, "прочность");
		this.torque = Numbers.most(torque, "прочность");
		return this;
	}

	@Override
	public JointPlan collide(boolean collide) {
		this.collide = Optional.of(collide);
		return this;
	}

	@Override
	public JointPlan axes(@Nullable Quaterniondc a, @Nullable Quaterniondc b) {
		own = new Quaterniondc[] {unit(a), unit(b)};
		return this;
	}

	private static Quaterniondc unit(@Nullable Quaterniondc turn) {
		if (turn != null && !(turn.isFinite() && turn.lengthSquared() > 1e-12)) {
			throw new IllegalArgumentException("Не поворот: " + turn);
		}
		return turn == null ? STRAIGHT : new Quaterniond(turn).normalize();
	}

	@Override
	public JointPlan passing() {
		passing = true;
		return this;
	}

	@Override
	public Joint add(ServerLevel level) {
		Links links = ServerConstructs.of(level).links();
		boolean holds = links.holds(a.pos()) && links.holds(b.pos());
		Vec3 at = a.pos() == null ? Constructs.toWorld(level, a.at()) : Constructs.beside(level, a.at(), Vec3.atCenterOf(a.pos()));
		Vec3 world = Constructs.toWorld(level, at);
		BlockPos from = a.pos() == null ? BlockPos.containing(at) : a.pos(), to = b.pos() == null ? BlockPos.containing(world) : b.pos();
		// оси второго конца сейчас смотрят туда же, куда и первого: отсюда и считается нуль
		Quaterniondc first = axes, second = turn(level, to).conjugate().mul(turn(level, from)).mul(axes);
		Vec3 there = world;
		if (own != null) {
			first = own[0].mul(axes, new Quaterniond());
			second = own[1].mul(axes, new Quaterniond());
			there = Constructs.toWorld(level, b.at());
			to = b.pos() == null ? BlockPos.containing(there) : to;
		}
		ServerJoint joint = new ServerJoint(UUID.randomUUID(), kind, Anchor.of(from, at, first, a.pos() == null),
				Anchor.of(to, Constructs.beside(level, there, Vec3.atCenterOf(to)), second, b.pos() == null),
				ways, motors, force, torque, collide, List.of(0f, 0f, 0f, 0f, 0f, 0f));
		joint.passing = passing;
		links.add(joint, holds);
		return joint;
	}

	/** Как повёрнута конструкция, чья это клетка; у мира поворота нет. */
	private static Quaterniond turn(ServerLevel level, BlockPos cell) {
		ServerConstruct construct = ServerConstructs.at(level, cell);
		return construct == null ? new Quaterniond() : new Quaterniond(construct.frame().turn());
	}
}
