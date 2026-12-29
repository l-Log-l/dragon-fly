package dev.dragonfly.construct;

import dev.dragonfly.Tuning;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.content.Contents;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.net.GunPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.jspecify.annotations.Nullable;

/**
 * Конструкция в грави-пушке. Точка, за которую игрок взялся, идёт туда, куда он смотрит, и вокруг неё же конструкция поворачивается, как
 * он велел. Ведут её {@link Tow моторы}, а с какой скоростью — решает {@link Grasp её вес}. Стоит игрок на палубе — она ему вместо земли:
 * ноша плывёт, поворачивается и качается с ней вместе. А взялся за ту палубу, на которой стоит, — летит на ней туда, куда отвёл взгляд.
 */
final class Grip {
	/** На столько дальше она может отстать или отлететь, пока не вырвалась, блоков. */
	private static final double SLACK = 32;
	/** Тяготение, блоков/с²: столько сил уходит на то, чтобы она просто висела. */
	/** Такими шагами цель подтягивается к игроку, если дальше мир уже не живёт, блоков. */
	private static final double STEP = 4;
	/** Пока взгляд отведён от взятой точки меньше этого, палуба под ногами висит на месте: точнее рука его не удержит. Блоков. */
	private static final double STEADY = 0.5;
	/** Быстрее этого палуба не уходит у него из-под ног, блоков/с²: тяготение у существ — 32. */
	private static final double SINK = 20;
	private static final double TICK = 0.05;

	final ServerPlayer player;
	final ServerConstruct construct;
	/** За что он держит, от нуля конструкции. */
	final Vec3 at;
	private final ServerConstructs constructs;
	private final Tow tow;
	private double reach;
	/** Палуба, от поворота которой отсчитан {@link #turn}; {@code null} — от осей мира. */
	private @Nullable ServerConstruct deck;
	private Quaterniondc turn;
	/** Сколько она весила, когда об этом рассказывали в последний раз. */
	private double told;

	Grip(ServerConstructs constructs, ServerPlayer player, ServerConstruct construct, Vec3 at) {
		this.player = player;
		this.construct = construct;
		this.at = at;
		this.constructs = constructs;
		tow = constructs.tow(construct);
		reach = Grips.NEAREST;
		turn = construct.frame().turn();
		told = construct.weight();
	}

	/** Та же рука, но на куске, в который ушла точка: он отломился, и клетки у него те же. */
	Grip onto(ServerConstruct piece) {
		Grip next = new Grip(constructs, player, piece, at);
		next.reach = reach;
		next.deck = deck;
		next.turn = turn;
		return next;
	}

	/** С пушкой ли он и вправе ли что-то двигать. */
	static boolean armed(ServerPlayer player) {
		return player.getMainHandItem().is(Contents.GRAVITY_GUN) && player.mayBuild() && !player.isSpectator() && player.isAlive() && !player.isRemoved() && !player.hasDisconnected();
	}

	/** Можно ли ему дотянуться до этой точки. */
	static void reachable(ServerPlayer player, ServerConstruct construct, Vec3 at) throws AssemblyException {
		if (player.getEyePosition().distanceTo(construct.frame().out(at.x, at.y, at.z)) > Grips.FARTHEST + SLACK) {
			throw Assembly.refusal("lost");
		}
	}

	/** Где она должна быть теперь. */
	void lead(GunPayload to) {
		reach = Mth.clamp(to.reach(), Grips.nearest(Ride.host(player) == construct), Grips.FARTHEST);
		deck = to.deck() == construct.id ? null : constructs.get(to.deck());
		turn = new Quaterniond(to.turn()).normalize();
	}

	/** Как она должна стоять в мире. */
	private Quaterniondc stance() {
		if (deck == null) {
			return turn;
		}
		Quaterniond stance = deck.frame().turn().mul(turn, new Quaterniond());
		if (constructs.get(deck.id) != deck) {
			// палубы больше нет: дальше — как стояла при ней
			deck = null;
			turn = stance;
		}
		return stance;
	}

	/**
	 * Держит ли он её ещё.
	 *
	 * @throws AssemblyException она вырвалась, и вот почему
	 */
	boolean holds() throws AssemblyException {
		if (!armed(player) || player.level() != construct.level() || !Tuning.MOVE.get()) {
			return false;
		}
		reachable(player, construct, at);
		return true;
	}

	/** Раз в тик, когда конструкции уже встали на новые места. */
	void pull() {
		if (!construct.embodied() || construct.frozen() || construct.mass() == 0) {
			return;
		}
		double weight = construct.weight();
		if (Math.abs(weight - told) > told / 100) {
			told = weight;
			construct.regripped = true;
		}
		Frame now = construct.frame();
		Vec3 held = now.out(at.x, at.y, at.z), center = construct.center(), middle = now.out(center.x, center.y, center.z), arm = held.subtract(middle);
		Grasp grasp = Grasp.of(weight);
		Vec3 spin = grasp.round(arm.length() + construct.size() / 2).along(now.turnTo(stance()));
		if (deck != null) {
			spin = spin.add(deck.spin());
		}
		// вокруг точки в руке, а не вокруг центра масс: что игрок взял, то на прицеле и остаётся
		Vec3 target = target(), way = target.subtract(held), whirl = construct.spin().cross(arm);
		Vec3 go = Ride.host(player) == construct ? ridden(grasp, way, construct.velocity().add(whirl)) : grasp.along(way).add(carried(target));
		tow.pull(go.subtract(whirl), spin, Physics.gravity(construct.level()) + grasp.push());
	}

	/** Он сам стоит на ней, и цель от неё не отстаёт: насколько отведён взгляд, с такой скоростью она и летит. */
	private static Vec3 ridden(Grasp grasp, Vec3 way, Vec3 now) {
		double far = way.length();
		Vec3 go = far <= STEADY ? Vec3.ZERO : grasp.along(way.scale(1 - STEADY / far));
		return new Vec3(go.x, Math.max(go.y, now.y - SINK * TICK), go.z);
	}

	/** Куда смотрит игрок — но не дальше мест, где мир ещё живёт: там она замерла бы, и назад её было бы не позвать. */
	private Vec3 target() {
		Vec3 eyes = player.getEyePosition(), look = player.getLookAngle();
		double far = reach, least = Math.min(reach, Grips.NEAREST);
		while (far > least && !construct.level().isPositionEntityTicking(BlockPos.containing(eyes.add(look.scale(far))))) {
			far -= STEP;
		}
		return eyes.add(look.scale(Math.max(far, least)));
	}

	/** С какой скоростью прицел несёт корабль, на котором стоит сам игрок: без неё ноша отставала бы тем сильнее, чем быстрее он плывёт. */
	private Vec3 carried(Vec3 target) {
		Construct ship = Ride.host(player);
		if (ship == null) {
			return Vec3.ZERO;
		}
		Vec3 eyes = player.getEyePosition(), arm = target.subtract(eyes);
		// взгляд палуба поворачивает только вокруг отвеса, и прицел при этом идёт по дуге
		Vec3 swing = arm.subtract(arm.yRot((float) Math.toRadians(ship.before().yawTo(ship.frame()))));
		return ship.speedNow(eyes).add(swing).scale(20);
	}

	void lost() {
		tow.lost();
	}

	void release() {
		tow.release();
	}
}
