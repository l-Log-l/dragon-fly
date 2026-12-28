package dev.dragonfly.construct;

import dev.dragonfly.engine.EngineWorld;
import dev.dragonfly.engine.protocol.Bend;
import dev.dragonfly.engine.protocol.Bends;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.engine.protocol.Pose;
import dev.dragonfly.engine.protocol.Strung;
import dev.dragonfly.engine.protocol.Tie;
import dev.dragonfly.net.RopePayload;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/** Верёвка: общее у той, что завязана с обеих сторон, и у той, чей конец в руке. */
abstract class Cord extends Link {
	/** Длиннее движок верёвок не держит, блоков. */
	static final float LONGEST = 256;
	/** Такую на глаз не растянуть: Н при растяжении вдвое. */
	private static final float STIFF = 4e8f;
	/** А та, что может порваться, перед этим вытягивается на такую долю. */
	private static final float GIVES = 0.1f;
	/** Чанки вдоль верёвки смотрят через столько блоков и с таким запасом в стороны. */
	private static final int STEP = 4;

	private static final AtomicInteger THREADS = new AtomicInteger();

	/** Под каким номером её знают игроки. Завязали конец, который был в руке, — а нить всё та же. */
	final int thread;
	/** Как держится каждый из концов и какой формы был его блок, когда его завязали. */
	private final Knot.Kind[] kinds;
	private final @Nullable VoxelShape[] shapes = new VoxelShape[2];
	/** Рвётся от большей силы, Н. */
	final float strength;
	/** Сколько её выдано, блоков. */
	float rest;
	/** Где она гнётся, от первого конца ко второму. */
	List<Kink> kinks;
	/** Натяжение за последний шаг: среднее и наибольшее, Н. */
	float tension, strain;
	/** Чанки мира вдоль неё; {@code null} — пока никто не спрашивал. */
	private @Nullable LongOpenHashSet chunks;

	/** Кому из игроков её показали и какой. */
	final Set<ServerPlayer> watchers = new ReferenceOpenHashSet<>();
	@Nullable RopePayload told;
	/** Сменилось ли в ней что-нибудь с тех пор. */
	boolean stirred = true;
	/** Не пора ли, не дожидаясь срока, посмотреть, кто её видит. */
	boolean fresh = true;

	Cord(UUID uuid, int thread, Anchor a, Anchor b, Knot.Kind kindA, Knot.Kind kindB, float rest, float strength, List<Kink> kinks) {
		super(uuid, a, b);
		this.thread = thread;
		this.kinds = new Knot.Kind[] {kindA, kindB};
		this.rest = rest;
		this.strength = strength;
		this.kinks = List.copyOf(kinks);
	}

	/** Номер для новой нити. */
	static int spin() {
		return THREADS.incrementAndGet();
	}

	Anchor end(int end) {
		return end == 0 ? a : b;
	}

	Knot.Kind kind(int end) {
		return kinds[end];
	}

	Knot knot(int end) {
		return new Knot(end(end).cell(), end(end).at(), kinds[end]);
	}

	// где она

	@Override
	IntSet plots() {
		IntSet plots = super.plots();
		for (Kink kink : kinks) {
			if (Yard.contains(kink.cell())) {
				plots.add(Yard.plot(kink.cell().getX(), kink.cell().getZ()));
			}
		}
		return plots;
	}

	/** Где она идёт в мире: первый конец, все изгибы по порядку, второй. */
	List<Vec3> path() {
		List<Vec3> path = new ArrayList<>(kinks.size() + 2);
		path.add(links.world(a.at()));
		kinks.forEach(kink -> path.add(links.world(kink.at())));
		path.add(links.world(b.at()));
		path.removeIf(Objects::isNull);
		return path;
	}

	/** Сколько её нужно, чтобы достать от конца до конца, блоков. */
	double span() {
		return length(path());
	}

	static double length(List<Vec3> path) {
		double length = 0;
		for (int i = 1; i < path.size(); i++) {
			length += path.get(i).distanceTo(path.get(i - 1));
		}
		return length;
	}

	/** Чанки мира, без которых движку вдоль неё смотреть не на что. */
	LongSet chunks() {
		if (chunks == null) {
			chunks = new LongOpenHashSet();
			List<Vec3> path = path();
			for (int i = 1; i < path.size(); i++) {
				Vec3 from = path.get(i - 1), to = path.get(i);
				int steps = Mth.ceil(from.distanceTo(to) / STEP);
				for (int step = 0; step <= steps; step++) {
					Vec3 at = from.lerp(to, steps == 0 ? 0 : (double) step / steps);
					for (int side = 0; side < 4; side++) {
						chunks.add(ChunkPos.asLong(Mth.floor(at.x + ((side & 1) == 0 ? STEP : -STEP)) >> 4, Mth.floor(at.z + ((side & 2) == 0 ? STEP : -STEP)) >> 4));
					}
				}
			}
		}
		return chunks;
	}

	/** Сдвинулась. {@code true} — теперь ей нужны другие чанки. */
	boolean strays() {
		stirred = true;
		LongSet was = chunks;
		chunks = null;
		return !chunks().equals(was);
	}

	@Override
	boolean rides(LongSet went) {
		return super.rides(went) || kinks.stream().anyMatch(kink -> went.contains(kink.cell().asLong()));
	}

	@Override
	void moved(LongSet went, Placement there, @Nullable BoundingBox ship) {
		super.moved(went, there, null);
		kinks = kinks.stream().map(kink -> went.contains(kink.cell().asLong()) ? kink.moved(there) : kink).toList();
		strays();
	}

	/** Конструкции на этом месте двора больше нет: о ней верёвка только гнулась. */
	void unbend(int plot) {
		kinks = kinks.stream().filter(kink -> !Yard.contains(kink.cell()) || Yard.plot(kink.cell().getX(), kink.cell().getZ()) != plot).toList();
		strays();
	}

	@Override
	boolean reshaped(BlockPos pos) {
		for (int end = 0; end < 2; end++) {
			VoxelShape was = shapes[end];
			if (end(end).air() || !end(end).cell().equals(pos) || was == null) {
				continue;
			}
			VoxelShape now = Knot.shape(links.level, pos);
			if (Shapes.joinIsNotEmpty(was, now, BooleanOp.NOT_SAME)) {
				Knot before = knot(end), again = before.again(links.level, was);
				if (again == null) {
					return false;
				}
				if (!again.equals(before)) {
					hook(end, again);
				}
				shapes[end] = now;
			}
		}
		return true;
	}

	// движок

	/** Есть ли вокруг неё всё, что ей нужно. Между двумя местами мира она не держит никого и держать мир загруженным не вправе. */
	@Override
	boolean fits(@Nullable ServerConstruct one, @Nullable ServerConstruct two) {
		return Links.ready(a, one) && Links.ready(b, two) && links.around(this);
	}

	@Override
	void put(Orders orders, @Nullable ServerConstruct one, @Nullable ServerConstruct two) {
		orders.cord(handle, tie(0), tie(1), rest, strength < Float.MAX_VALUE ? strength / GIVES : STIFF, strength);
		List<Bend> bends = new ArrayList<>(kinks.size());
		for (Kink kink : kinks) {
			ServerConstruct under = links.on(kink.cell());
			bends.add(kink.bend(under == null ? 0 : under.id, under == null ? Vec3i.ZERO : under.zero));
		}
		if (!bends.isEmpty()) {
			// её могли только что посадить вместе с кораблём: движок должен знать землю такой, какая она уже есть
			links.ground();
			orders.lay(handle, new Bends(bends));
		}
		for (int end = 0; end < 2; end++) {
			shapes[end] = end(end).air() ? null : Knot.shape(links.level, end(end).cell());
		}
	}

	Tie tie(int end) {
		Anchor anchor = end(end);
		ServerConstruct ship = links.on(anchor.cell());
		Vec3i zero = ship == null ? Vec3i.ZERO : ship.zero;
		Pose at = anchor.pose(zero);
		BlockPos cell = anchor.cell().subtract(zero);
		Tie tie = new Tie();
		tie.body = ship == null ? 0 : ship.id;
		tie.pointX = at.x();
		tie.pointY = at.y();
		tie.pointZ = at.z();
		tie.fast = kinds[end].fast();
		tie.blockX = cell.getX();
		tie.blockY = cell.getY();
		tie.blockZ = cell.getZ();
		return tie;
	}

	/** Перецепляет конец: он теперь здесь. Указатели у {@link Links} — дело того, кто перецепил. */
	void hook(int end, Knot knot) {
		if (end == 0) {
			a = knot.anchor();
		} else {
			b = knot.anchor();
		}
		kinds[end] = knot.kind();
		shapes[end] = knot.kind() == Knot.Kind.AIR ? null : Knot.shape(links.level, knot.cell());
		strays();
		links.hitch(this, end);
	}

	/** Выдаёт столько, блоков. */
	void pay(float rest) {
		this.rest = rest;
		stirred = true;
		if (handle != 0) {
			links.orders().pay(handle, rest);
		}
	}

	@Override
	void cut(Orders orders) {
		orders.untie(handle);
	}

	/** Спрашивать движок не о чем: о каждой перемене он говорит сам. */
	@Override
	void look(EngineWorld engine) {
	}

	/** Какой она стала за шаг. */
	void strung(Strung now, List<Kink> kinks) {
		rest = now.rest;
		tension = now.tension;
		strain = now.strain;
		this.kinks = List.copyOf(kinks);
	}
}
