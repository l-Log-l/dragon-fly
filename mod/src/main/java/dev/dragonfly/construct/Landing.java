package dev.dragonfly.construct;

import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.engine.protocol.Pose;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.jspecify.annotations.Nullable;

/**
 * Посадка: конструкция встаёт на сетку мира, и её блоки снова становятся блоками мира. К месту её подводят моторы движка, поэтому по
 * дороге она никого не проходит насквозь и везёт тех, кто на ней. А уж встав ровно, меняется местами с миром за один тик.
 */
final class Landing {
	/** Быстрее не посадить: сначала пусть остановится, блоков и радиан в секунду. */
	private static final double FAST = 5, SPINNING = 1.5;
	/** Какую долю оставшегося пути она проходит за секунду и быстрее чего не движется, блоков и радиан в секунду. */
	private static final double PACE = 5, SWIFT = 4, TURNING = 2;
	/** Так она поворачивается, пока ещё не поднялась: если поднять мешает крыша, понемногу довернёт и под ней, радиан в секунду. */
	private static final double CREEP = 0.25;
	/** Во скольких местах оставшегося поворота смотреть, как низко уйдёт её край. */
	private static final int LOOKS = 8;
	/** Сильнее моторы её не тянут, блоков/с²: тяготение, и ещё столько же сверху. */
	private static final float PULL = 20;
	/** Ближе этого она уже на месте; если упёрлась, хватит и второго, блоков. */
	private static final double THERE = 1 / 64.0, ALMOST = 0.25;
	/** Столько тиков она ещё пробует, если к месту больше не приближается. */
	private static final int PATIENCE = 100;
	/** Если ближайшее место занято, пробует соседние, не дальше стольких блоков; сначала — ближние, из равных — верхние. */
	private static final int REACH = 2;
	private static final List<Vec3i> SHIFTS = shifts();

	private final ServerConstructs constructs;
	private final ServerConstruct construct;
	private final long joint;
	/** Кто попросил: ему и ответ. */
	private final @Nullable UUID who;
	/** Клетка двора, в которой напоследок сойдётся волна; {@code null} — обойтись без неё. */
	private final @Nullable BlockPos heart;
	private final boolean glued;
	/** Прошла ли уже волна. */
	private boolean waved;
	private Placement goal;
	/** Сколько ей оставалось пути, когда было меньше всего, и сколько тиков с тех пор прошло. */
	private double closest = Double.MAX_VALUE;
	private int ticks;
	/** Есть ли уже моторы в движке. */
	private boolean guided;

	private Landing(ServerConstructs constructs, ServerConstruct construct, long joint, @Nullable ServerPlayer who, @Nullable BlockPos heart, boolean glued) throws AssemblyException {
		this.constructs = constructs;
		this.construct = construct;
		this.joint = joint;
		this.who = who == null ? null : who.getUUID();
		this.heart = heart;
		this.glued = glued;
		goal = place(construct, who);
	}

	private static List<Vec3i> shifts() {
		List<Vec3i> all = new ArrayList<>();
		for (BlockPos by : BlockPos.betweenClosed(-REACH, -REACH, -REACH, REACH, REACH, REACH)) {
			all.add(by.immutable());
		}
		all.sort(Comparator.comparingDouble((Vec3i by) -> by.distSqr(Vec3i.ZERO)).thenComparingInt(by -> -by.getY()));
		return List.copyOf(all);
	}

	/** @throws AssemblyException она несётся или рядом нет места */
	static Landing begin(ServerConstructs constructs, ServerConstruct construct, long joint, @Nullable ServerPlayer who, @Nullable BlockPos heart, boolean glued)
			throws AssemblyException {
		if (construct.velocity().length() > FAST || construct.spin().length() > SPINNING) {
			throw Assembly.refusal("too_fast");
		}
		return new Landing(constructs, construct, joint, who, heart, glued);
	}

	// место

	private static Placement place(ServerConstruct construct, @Nullable ServerPlayer who) throws AssemblyException {
		Placement ideal = Placement.nearest(construct.zero, construct.frame(), construct.box());
		long[] cells = construct.cells().toLongArray();
		// блок, о который споткнулось прошлое место, скорее всего мешает и этому
		int stumble = 0;
		for (Vec3i by : SHIFTS) {
			Placement tried = ideal.moved(by);
			stumble = blocked(construct.level(), cells, tried, who, stumble);
			if (stumble < 0) {
				return tried;
			}
		}
		throw Assembly.refusal("no_space");
	}

	/** Какая клетка не встаёт на это место; -1 — встают все. */
	private static int blocked(ServerLevel level, long[] cells, Placement there, @Nullable ServerPlayer who, int first) {
		for (int i = 0; i < cells.length; i++) {
			int next = i + first < cells.length ? i + first : i + first - cells.length;
			if (!free(level, there.of(BlockPos.of(cells[next])), who)) {
				return next;
			}
		}
		return -1;
	}

	/** Мешает только то, во что можно упереться. Трава и провод рассыплются, вода расступится. */
	private static boolean free(ServerLevel level, BlockPos pos, @Nullable ServerPlayer who) {
		if (level.isOutsideBuildHeight(pos) || !level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos) || who != null && !level.mayInteract(who, pos)) {
			return false;
		}
		BlockState state = level.getBlockState(pos);
		return state.isAir() || state.canBeReplaced()
				|| state.getCollisionShape(level, pos).isEmpty() && !state.hasBlockEntity() && state.getDestroySpeed(level, pos) >= 0;
	}

	// путь

	/** Раз в тик, когда конструкции уже встали на новые места. {@code true} — посадка окончена, удачно или нет. */
	boolean tick() {
		if (!construct.embodied() || construct.frozen() || construct.mass() == 0 || construct.wave != null) {
			return false;
		}
		double left = construct.frame().apart(goal.frame(), construct.box());
		if (left < THERE || ++ticks > PATIENCE && left < ALMOST) {
			return settle();
		}
		if (ticks > PATIENCE) {
			say(Assembly.refusal("obstructed").reason());
			return true;
		}
		guide();
		return false;
	}

	/**
	 * Моторы ведут её к месту, тем медленнее, чем ближе. Держат они и вес, и качку, поэтому промаха не остаётся. Лежащая вверх дном
	 * сперва поднимается: поворачиваясь, она встанет на ребро, и под ним должно хватить места.
	 */
	private void guide() {
		Orders orders = constructs.orders();
		Frame now = construct.frame(), there = goal.frame();
		Vec3 center = construct.center();
		double lift = lift(now, there, center);
		Vec3 to = there.out(center.x, center.y, center.z).add(0, lift, 0);
		if (!guided) {
			guided = true;
			orders.joint(joint, 0, Pose.fixed(to.x), Pose.fixed(to.y), Pose.fixed(to.z), 0, 0, 0, 1 << 30,
					construct.id, Pose.fixed(center.x), Pose.fixed(center.y), Pose.fixed(center.z), 0, 0, 0, 1 << 30, 0b111111, true);
		}
		double size = Math.max(construct.box().getMaxPosition().distanceTo(construct.box().getMinPosition()), 1);
		Vec3 way = to.subtract(now.out(center.x, center.y, center.z)), turn = turn(now, there);
		double rest = way.length() + turn.length() * size / 2;
		if (rest < closest - ALMOST) {
			closest = rest;
			ticks = 0;
		}
		// большой корабль так просто не остановить: быстрее он движется и вертится, только пока есть где затормозить
		Vec3 go = most(way.scale(PACE), Math.min(Math.max(SWIFT, lift / 3), Math.sqrt(PULL * way.length())));
		turn = most(turn.scale(PACE), way.y > ALMOST ? CREEP : Math.min(TURNING, Math.sqrt(2 * PULL / size * turn.length())));
		float force = construct.mass() * PULL;
		// момент, который разгонит её край так же, как сила — середину
		float torque = force * (float) size / 6;
		orders.motor(joint, 0, (float) go.x, force);
		orders.motor(joint, 1, (float) go.y, force);
		orders.motor(joint, 2, (float) go.z, force);
		orders.motor(joint, 3, (float) turn.x, torque);
		orders.motor(joint, 4, (float) turn.y, torque);
		orders.motor(joint, 5, (float) turn.z, torque);
	}

	/** На сколько выше места держать её середину, чтобы на оставшемся повороте ни один край не ушёл ниже дна этого места. */
	private double lift(Frame now, Frame there, Vec3 center) {
		double deepest = 0;
		for (int i = 0; i < LOOKS; i++) {
			deepest = Math.max(deepest, under(now.toward(there, (double) i / LOOKS, center), center));
		}
		return Math.max(deepest - under(there, center), 0);
	}

	/** На сколько ниже её середины самый нижний край. */
	private double under(Frame frame, Vec3 center) {
		return frame.out(center.x, center.y, center.z).y - frame.out(construct.box()).minY;
	}

	private static Vec3 most(Vec3 speed, double most) {
		double length = speed.length();
		return length > most ? speed.scale(most / length) : speed;
	}

	/** Вокруг чего и на сколько радиан повернуть одну позу до другой, в осях мира. */
	private static Vec3 turn(Frame from, Frame to) {
		Quaterniond by = to.turn().mul(from.turn().conjugate(new Quaterniond()), new Quaterniond());
		Vec3 axis = new Vec3(by.x, by.y, by.z);
		double half = axis.length();
		return half < 1e-9 ? Vec3.ZERO : axis.scale(2 * Math.atan2(half, Math.abs(by.w)) / half * (by.w < 0 ? -1 : 1));
	}

	long joint() {
		return joint;
	}

	/** Движок сменился и моторов не помнит. */
	void lost() {
		guided = false;
	}

	/** Отпускает конструкцию: дальше она сама по себе. */
	void release() {
		if (guided) {
			guided = false;
			constructs.orders().detach(joint);
		}
	}

	// конец

	/** Встала. {@code false} — ещё не всё: пока шла, место заняли, и пойдёт к другому, или на прощание по ней пошла волна. */
	private boolean settle() {
		ServerPlayer player = player();
		try {
			if (blocked(construct.level(), construct.cells().toLongArray(), goal, player, 0) >= 0) {
				goal = place(construct, player);
				closest = Double.MAX_VALUE;
				waved = false;
				release();
				return false;
			}
		} catch (AssemblyException refused) {
			say(refused.reason());
			return true;
		}
		if (heart != null && !waved) {
			waved = true;
			constructs.wave(construct, Wave.over(construct, heart, true, glued), true);
			return false;
		}
		constructs.land(construct, goal);
		say(Component.translatable("construct.dragonfly.landed"));
		return true;
	}

	private @Nullable ServerPlayer player() {
		return who == null ? null : construct.level().getServer().getPlayerList().getPlayer(who);
	}

	private void say(Component message) {
		ServerPlayer player = player();
		if (player != null) {
			player.displayClientMessage(message, true);
		}
	}
}
