package dev.dragonfly.construct;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.dragonfly.api.physics.Loss;
import dev.dragonfly.api.physics.Rope;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.yard.Yard;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Верёвка, завязанная с обеих сторон. */
public final class ServerRope extends Cord implements Rope {
	private static final Codec<Knot.Kind> KIND = Names.codec(Knot.Kind.values());
	/** Перемена длины меньше этого — не перемена, блоков. */
	private static final float SAME = 1 / 512f;

	/**
	 * Лебёдка.
	 *
	 * @param to    сколько верёвки должно остаться, блоков
	 * @param speed с какой скоростью, блоков в секунду
	 * @param most  с какой силой тянет, Н
	 */
	private record Winch(float to, float speed, float most) {
		static final Codec<Winch> CODEC = RecordCodecBuilder.create(i -> i.group(
				Codec.FLOAT.fieldOf("to").forGetter(Winch::to),
				Codec.FLOAT.fieldOf("speed").forGetter(Winch::speed),
				Codec.FLOAT.fieldOf("most").forGetter(Winch::most)
		).apply(i, Winch::new));
	}

	static final Codec<ServerRope> CODEC = RecordCodecBuilder.create(i -> i.group(
			UUIDUtil.CODEC.fieldOf("uuid").forGetter(ServerRope::uuid),
			Anchor.CODEC.fieldOf("a").forGetter(rope -> rope.a),
			Anchor.CODEC.fieldOf("b").forGetter(rope -> rope.b),
			KIND.fieldOf("knot_a").forGetter(rope -> rope.kind(0)),
			KIND.fieldOf("knot_b").forGetter(rope -> rope.kind(1)),
			Codec.FLOAT.fieldOf("rest").forGetter(rope -> rope.rest),
			Codec.FLOAT.optionalFieldOf("strength", Float.MAX_VALUE).forGetter(rope -> rope.strength),
			Winch.CODEC.optionalFieldOf("winch").forGetter(rope -> Optional.ofNullable(rope.winch)),
			Kink.CODEC.listOf().optionalFieldOf("kinks", List.of()).forGetter(rope -> rope.kinks),
			// предмет из мода, которого больше нет, верёвку с собой не заберёт
			ItemStack.CODEC.lenientOptionalFieldOf("drops").forGetter(rope -> rope.drops.isEmpty() ? Optional.empty() : Optional.of(rope.drops)),
			Codec.BOOL.optionalFieldOf("fixed", false).forGetter(rope -> rope.fixed),
			Identifier.CODEC.optionalFieldOf("look").forGetter(rope -> Optional.ofNullable(rope.look))
	).apply(i, (uuid, a, b, kindA, kindB, rest, strength, winch, kinks, drops, fixed, look) -> {
		ServerRope rope = new ServerRope(uuid, spin(), a, b, kindA, kindB, rest, strength, kinks, drops.orElse(ItemStack.EMPTY), fixed, look.orElse(null));
		rope.winch = winch.orElse(null);
		return rope;
	}));

	private @Nullable Winch winch;
	private final ItemStack drops;
	/** Закреплена ли она намертво: ни игроку, ни огню с ней ничего не сделать. */
	final boolean fixed;
	/** Кто её рисует; {@code null} — сама основа. */
	final @Nullable Identifier look;
	/** До какого тика её тянут или травят руками; 0 — никто. */
	private long hauled;
	/** Где её разрезали и где упадёт моток; {@code null} — решится само. */
	private @Nullable Vec3 split, falls;

	ServerRope(UUID uuid, int thread, Anchor a, Anchor b, Knot.Kind kindA, Knot.Kind kindB, float rest, float strength, List<Kink> kinks, ItemStack drops, boolean fixed, @Nullable Identifier look) {
		super(uuid, thread, a, b, kindA, kindB, rest, strength, kinks);
		this.drops = drops;
		this.fixed = fixed;
		this.look = look;
	}

	public static @Nullable Rope get(ServerLevel level, int thread) {
		return ServerConstructs.of(level).links().ropes().stream().filter(rope -> rope.thread == thread).findFirst().orElse(null);
	}

	public static @Nullable Rope get(ServerLevel level, UUID uuid) {
		return ServerConstructs.of(level).links().get(uuid) instanceof ServerRope rope ? rope : null;
	}

	public static List<Rope> at(ServerLevel level, BlockPos pos) {
		return ropes(ServerConstructs.of(level).links().at(pos));
	}

	public static List<Rope> of(dev.dragonfly.api.Construct construct) {
		if (!(construct instanceof ServerConstruct one)) {
			throw new IllegalArgumentException("О верёвках знает только сервер: проверьте level.isClientSide()");
		}
		// на ней могут и просто лежать чужие
		return ropes(ServerConstructs.of(one.level()).links().of(one.plot).stream().filter(link -> link.a.plot() == one.plot || link.b.plot() == one.plot).toList());
	}

	private static List<Rope> ropes(List<Link> links) {
		return links.stream().filter(ServerRope.class::isInstance).<Rope>map(link -> (ServerRope) link).toList();
	}

	/** Под каким номером её знают игроки. */
	public int thread() {
		return thread;
	}

	/** Моток, из которого она сделана. */
	ItemStack drops() {
		return drops;
	}

	// движок

	@Override
	void put(Orders orders, @Nullable ServerConstruct one, @Nullable ServerConstruct two) {
		super.put(orders, one, two);
		hauled = 0;
		if (winch != null) {
			wind(orders);
		}
	}

	private void wind(Orders orders) {
		if (winch == null) {
			orders.reel(handle, 0, 0, 0, LONGEST);
		} else if (winch.to < rest) {
			orders.reel(handle, winch.speed, winch.most, winch.to, LONGEST);
		} else {
			orders.reel(handle, -winch.speed, winch.most, 0, winch.to);
		}
	}

	private void winch(@Nullable Winch now) {
		// любой приказ верёвке будит обе стороны, поэтому о том, что и так известно, движку не говорят
		if (gone || Objects.equals(winch, now)) {
			return;
		}
		winch = now;
		hauled = 0;
		links.save();
		if (handle != 0) {
			wind(links.orders());
		}
	}

	/**
	 * Тянут или травят руками, пока держат кнопку.
	 *
	 * @param speed блоков в секунду: больше нуля — тянут на себя
	 * @param most  с какой силой, Н
	 * @param until до какого тика, если больше не щёлкнут
	 * @return {@code false} — её ведёт лебёдка, и руками с ней не справиться
	 */
	boolean haul(float speed, float most, float longest, long until) {
		if (handle == 0 || winch != null) {
			return false;
		}
		hauled = until;
		links.orders().reel(handle, speed, most, 0, Math.max(longest, rest));
		return true;
	}

	/** Отпустили ли руки. */
	void ease(long now) {
		if (hauled != 0 && now >= hauled) {
			hauled = 0;
			links.save();
			if (handle != 0 && winch == null) {
				wind(links.orders());
			}
		}
	}

	// конец

	/** Перерезали здесь, а моток упадёт там. Места — в мире. */
	void cut(Vec3 at, Vec3 falls) {
		split = at;
		this.falls = falls;
		links.lose(this, Loss.CUT);
	}

	/** Пережгли здесь: моток упадёт у того конца, где огня нет. */
	void burn(Vec3 at) {
		List<Vec3> path = path();
		cut(at, beside(path, path.getLast().distanceToSqr(at) > path.getFirst().distanceToSqr(at)));
	}

	/** Отвязали этот её конец, у него упадёт и моток. */
	void untie(int end) {
		List<Vec3> path = path();
		split = links.world(end(end).at());
		falls = path.size() < 2 ? split : beside(path, end == 1);
		links.lose(this, Loss.UNHOOKED);
	}

	@Override
	void last(Loss why) {
		List<Vec3> path = path();
		if (path.size() < 2) {
			return;
		}
		if (why == Loss.UNHOOKED && split == null) {
			split = freed() == 0 ? path.getFirst() : path.getLast();
		} else if (why == Loss.BROKEN) {
			split = weakest(path);
		}
		if (falls == null) {
			Vec3 first = path.getFirst(), last = path.getLast();
			// порвалась — моток у того конца, что в мире: за кораблём его не догнать
			boolean second = why == Loss.BROKEN ? a.plot() != Anchor.WORLD && b.plot() == Anchor.WORLD : split != null && split.distanceToSqr(last) < split.distanceToSqr(first);
			if ((second ? last : first).y < links.level.getMinY()) {
				second = !second;
			}
			falls = beside(path, second);
		}
		links.rigging().gone(this, why == Loss.REMOVED ? null : split);
	}

	/** Ближнее к узлу место на верёвке, где моток помещается: из блока игра вышвырнула бы его на несколько блоков в сторону. */
	private Vec3 beside(List<Vec3> path, boolean second) {
		List<Vec3> way = second ? path.reversed() : path;
		AABB room = EntityType.ITEM.getDimensions().makeBoundingBox(Vec3.ZERO).inflate(0.01);
		for (int i = 1; i < way.size(); i++) {
			Vec3 from = way.get(i - 1), to = way.get(i);
			int steps = Mth.ceil(from.distanceTo(to) / 0.125);
			for (int step = 0; step <= steps; step++) {
				Vec3 at = from.lerp(to, (double) step / Math.max(steps, 1));
				if (fits(room, at)) {
					return at;
				}
			}
		}
		return way.getFirst();
	}

	/** Пусто ли здесь и в мире, и на кораблях. */
	private boolean fits(AABB room, Vec3 at) {
		if (!links.level.noCollision(room.move(at))) {
			return false;
		}
		for (Construct ship : Constructs.of(links.level).about(at.x, at.y, at.z)) {
			if (!links.level.noCollision(room.move(ship.toYard(at)))) {
				return false;
			}
		}
		return true;
	}

	/** Который из концов остался без блока. */
	private int freed() {
		for (int end = 0; end < 2; end++) {
			Anchor anchor = end(end);
			if (!anchor.air() && (Yard.contains(anchor.cell()) && links.on(anchor.cell()) == null || Knot.shape(links.level, anchor.cell()).isEmpty())) {
				return end;
			}
		}
		return 0;
	}

	/** Рвётся верёвка там, где согнута круче всего, а прямая — у самого узла: узел отнимает у неё до половины прочности. */
	private static Vec3 weakest(List<Vec3> path) {
		Vec3 worst = path.getFirst().lerp(path.get(1), 0.02);
		double sharp = 0.2;
		for (int i = 1; i < path.size() - 1; i++) {
			Vec3 in = path.get(i).subtract(path.get(i - 1)).normalize(), out = path.get(i + 1).subtract(path.get(i)).normalize();
			double turn = 1 - in.dot(out);
			if (turn > sharp) {
				sharp = turn;
				worst = path.get(i);
			}
		}
		return worst;
	}

	@Override
	void farewell(Loss why) {
		if (why != Loss.REMOVED && !drops.isEmpty() && falls != null) {
			ItemEntity coil = new ItemEntity(links.level, falls.x, falls.y, falls.z, drops.copy());
			coil.setDefaultPickUpDelay();
			links.level.addFreshEntity(coil);
		}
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
	public double length() {
		return rest;
	}

	@Override
	public void length(double blocks) {
		float now = longest(blocks);
		stop();
		if (!gone && Math.abs(now - rest) > SAME) {
			pay(now);
			links.save();
		}
	}

	/** Длина, какая бывает. */
	static float longest(double blocks) {
		if (blocks >= 0 && blocks <= LONGEST) {
			return (float) blocks;
		}
		throw new IllegalArgumentException("Верёвка бывает от 0 до " + (int) LONGEST + " блоков: " + blocks);
	}

	@Override
	public double span() {
		return super.span();
	}

	@Override
	public double tension() {
		return handle == 0 ? 0 : tension;
	}

	@Override
	public List<Vec3> path() {
		return super.path();
	}

	@Override
	public void reel(double length, double speed) {
		reel(length, speed, strength == Float.MAX_VALUE ? Float.MAX_VALUE : strength / 2);
	}

	@Override
	public void reel(double length, double speed, double force) {
		winch(new Winch(longest(length), Numbers.most(Numbers.finite(speed, "скорость"), "скорость"), Numbers.most(force, "сила")));
	}

	@Override
	public void stop() {
		winch(null);
	}

	@Override
	public void cut(Vec3 at) {
		if (!gone) {
			links.engine();
			Vec3 place = Constructs.toWorld(links.level, Numbers.finite(at, "место"));
			cut(place, place);
			links.farewell();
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
		return "Rope[" + uuid + ", " + rest + " " + a.at() + " — " + b.at() + "]";
	}
}
