package dev.dragonfly.construct;

import dev.dragonfly.api.physics.Loss;
import dev.dragonfly.engine.EngineWorld;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.jspecify.annotations.Nullable;

/**
 * Соединения измерения. Помнит их игра — по клеткам, за которые они держатся, — а движок знает лишь о тех, у кого оба конца сейчас в нём и на
 * разных телах. Остальные ждут: конструкция лежит на диске или обе половины пока стоят в мире.
 *
 * <p>Соединённые конструкции — одна компания: вместе живут, вместе ложатся на диск и вместе встают.
 */
final class Links {
	private record Farewell(Link link, Loss why) {
	}

	final ServerLevel level;
	private final ServerConstructs constructs;
	private final Handles handles;
	private final Map<UUID, Link> all = new LinkedHashMap<>();
	/** Кто держится за блок в этой клетке. */
	private final Long2ObjectOpenHashMap<List<Link>> cells = new Long2ObjectOpenHashMap<>();
	/** У кого есть конец на этом месте двора. */
	private final Int2ObjectOpenHashMap<List<Link>> plots = new Int2ObjectOpenHashMap<>();
	/** Кто под каким номером работает в движке. */
	private final Long2ObjectOpenHashMap<Link> working = new Long2ObjectOpenHashMap<>();
	/** Кого пора завести в движке, если там уже есть оба конца. */
	private final Set<Link> pending = new LinkedHashSet<>();
	/** Клетки, за которые кто-то держится, а блок там сменился. */
	private final LongOpenHashSet touched = new LongOpenHashSet();
	/** О ком ещё не сказали модам, что их больше нет. */
	private final List<Farewell> farewells = new ArrayList<>();

	Links(ServerLevel level, ServerConstructs constructs, Handles handles) {
		this.level = level;
		this.constructs = constructs;
		this.handles = handles;
	}

	// диск

	/** @param known есть ли такое место двора: держаться за конструкцию, которой нет, некому */
	void load(Collection<? extends Link> saved, IntPredicate known) {
		for (Link link : saved) {
			if ((link.a.plot() == Anchor.WORLD || known.test(link.a.plot())) && (link.b.plot() == Anchor.WORLD || known.test(link.b.plot()))) {
				link.links = this;
				index(link);
			}
		}
	}

	/** Все шарниры, какими они стали к этой минуте. */
	List<ServerJoint> joints() {
		remember();
		return all.values().stream().filter(ServerJoint.class::isInstance).map(ServerJoint.class::cast).toList();
	}

	/** Спрашивает движок, кто в каком положении: сейчас их запишут на диск, или движок сменится. */
	void remember() {
		if (!working.isEmpty()) {
			EngineWorld engine = constructs.physics().world();
			working.values().forEach(link -> link.look(engine));
		}
	}

	/** Записать их на диск. */
	void save() {
		constructs.save();
	}

	// указатели

	private void index(Link link) {
		all.put(link.uuid, link);
		for (Anchor end : List.of(link.a, link.b)) {
			if (!end.air()) {
				list(cells.computeIfAbsent(end.cell().asLong(), key -> new ArrayList<>(1)), link);
			}
			if (end.plot() != Anchor.WORLD) {
				list(plots.computeIfAbsent(end.plot(), key -> new ArrayList<>(1)), link);
			}
		}
	}

	private static void list(List<Link> list, Link link) {
		if (!list.contains(link)) {
			list.add(link);
		}
	}

	private void forget(Link link) {
		all.remove(link.uuid);
		for (Anchor end : List.of(link.a, link.b)) {
			cells.computeIfPresent(end.cell().asLong(), (key, list) -> list.remove(link) && list.isEmpty() ? null : list);
			plots.computeIfPresent(end.plot(), (key, list) -> list.remove(link) && list.isEmpty() ? null : list);
		}
	}

	@Nullable Link get(UUID uuid) {
		return all.get(uuid);
	}

	List<Link> at(BlockPos pos) {
		return List.copyOf(cells.getOrDefault(pos.asLong(), List.of()));
	}

	/** У кого есть конец на этом месте двора. */
	List<Link> of(int plot) {
		return List.copyOf(plots.getOrDefault(plot, List.of()));
	}

	// компании

	/** Места двора, соединённые с этим, прямо или через других, и оно само. */
	IntList company(int plot) {
		IntLinkedOpenHashSet found = new IntLinkedOpenHashSet();
		found.add(plot);
		IntArrayList order = new IntArrayList(found);
		for (int i = 0; i < order.size(); i++) {
			for (Link link : plots.getOrDefault(order.getInt(i), List.of())) {
				for (Anchor end : List.of(link.a, link.b)) {
					if (end.plot() != Anchor.WORLD && found.add(end.plot())) {
						order.add(end.plot());
					}
				}
			}
		}
		return order;
	}

	/** Она и все, кто с ней соединён, из тех, что загружены. */
	List<ServerConstruct> company(ServerConstruct construct) {
		if (!plots.containsKey(construct.plot)) {
			return List.of(construct);
		}
		List<ServerConstruct> company = new ArrayList<>();
		company(construct.plot).forEach(plot -> {
			ServerConstruct one = constructs.onPlot(plot);
			if (one != null) {
				company.add(one);
			}
		});
		return company;
	}

	/** Чья это компания: у всех её мест двора — одно и то же число. Кто ни с кем не соединён, сам себе компания. */
	Int2IntMap companies() {
		Int2IntOpenHashMap companies = new Int2IntOpenHashMap();
		for (int plot : plots.keySet()) {
			if (!companies.containsKey(plot)) {
				company(plot).forEach(one -> companies.put(one, plot));
			}
		}
		return companies;
	}

	// жизнь

	/** Есть ли в этой клетке за что держаться; {@code null} — держатся не за блок. */
	boolean holds(@Nullable BlockPos pos) {
		if (pos == null) {
			return true;
		}
		ServerConstruct construct = ServerConstructs.at(level, pos);
		return (Yard.contains(pos) ? construct != null && construct.ready() : level.isLoaded(pos)) && !hollow(pos);
	}

	private boolean hollow(BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		return state.isAir() || state.liquid();
	}

	/** @param holds есть ли за что держаться обоим концам; нет — не выйдет ничего */
	void add(Link link, boolean holds) {
		link.links = this;
		if (!holds) {
			link.gone = true;
			return;
		}
		index(link);
		put(link);
		save();
	}

	/** Заводит в движке, если есть с чем и с чем. */
	private void put(Link link) {
		ServerConstruct one = constructs.onPlot(link.a.plot()), two = constructs.onPlot(link.b.plot());
		if (link.gone || link.handle != 0 || one == two || !ready(link.a, one) || !ready(link.b, two)) {
			return;
		}
		link.handle = handles.next();
		working.put(link.handle, link);
		link.put(orders(), one, two);
	}

	private static boolean ready(Anchor end, @Nullable ServerConstruct construct) {
		return end.plot() == Anchor.WORLD || construct != null && construct.embodied();
	}

	/** Убирает из движка, но не забывает: заведут его заново таким же. */
	private void lift(Link link) {
		if (link.handle != 0) {
			link.look(constructs.physics().world());
			link.cut(orders());
			drop(link);
		}
	}

	/** В движке его больше нет. */
	private void drop(Link link) {
		working.remove(link.handle);
		handles.release(link.handle);
		link.handle = 0;
	}

	/** Соединения больше нет. Моды узнают об этом, когда {@linkplain #farewell можно будет}. */
	void lose(Link link, Loss why) {
		if (!link.gone) {
			lift(link);
			link.gone = true;
			forget(link);
			pending.remove(link);
			farewells.add(new Farewell(link, why));
			save();
		}
	}

	/** Рассказывает модам, кого больше нет. В ответ они могут сделать что угодно. */
	void farewell() {
		if (!farewells.isEmpty()) {
			List<Farewell> now = List.copyOf(farewells);
			farewells.clear();
			now.forEach(one -> one.link.farewell(one.why));
		}
	}

	// что случилось

	/** Соединение не выдержало, и движок его уже убрал. */
	void snapped(long handle) {
		Link link = working.get(handle);
		if (link != null) {
			drop(link);
			lose(link, Loss.BROKEN);
		}
	}

	/** Сменился блок. Что из этого вышло, станет видно в конце тика: его могли тут же поставить снова. */
	void changed(BlockPos pos) {
		if (!cells.isEmpty() && cells.containsKey(pos.asLong())) {
			touched.add(pos.asLong());
		}
	}

	/** Блоки из этих клеток переехали, а за ними и концы. */
	void moved(LongSet went, Placement there) {
		Set<Link> moved = new LinkedHashSet<>();
		for (Long2ObjectMap.Entry<List<Link>> one : cells.long2ObjectEntrySet()) {
			if (went.contains(one.getLongKey())) {
				moved.addAll(one.getValue());
			}
		}
		BoundingBox ship = moved.isEmpty() ? null : ashore(went, there);
		for (Link link : moved) {
			lift(link);
			forget(link);
			link.a = !link.a.air() && went.contains(link.a.cell().asLong()) ? link.a.moved(there, ship) : link.a;
			link.b = !link.b.air() && went.contains(link.b.cell().asLong()) ? link.b.moved(there, ship) : link.b;
			index(link);
			pending.add(link);
		}
	}

	/** Какое место мира заняли переехавшие блоки; {@code null} — переехали не в мир. */
	private static @Nullable BoundingBox ashore(LongSet went, Placement there) {
		BoundingBox box = null;
		for (LongIterator cells = went.iterator(); cells.hasNext(); ) {
			BlockPos pos = BlockPos.of(there.of(cells.nextLong()));
			if (Yard.contains(pos)) {
				return null;
			}
			box = box == null ? new BoundingBox(pos) : box.encapsulate(pos);
		}
		return box;
	}

	/** Движок узнал о конструкции на этом месте двора. */
	void born(int plot) {
		pending.addAll(plots.getOrDefault(plot, List.of()));
	}

	/** Конструкция с этого места уходит из движка: на диск или насовсем. */
	void leaves(int plot) {
		of(plot).forEach(this::lift);
	}

	/** Её больше нет вовсе. */
	void vanished(int plot) {
		of(plot).forEach(link -> lose(link, Loss.UNHOOKED));
	}

	/** Новый движок о них не знает. */
	void lost() {
		pending.addAll(working.values());
		List.copyOf(working.values()).forEach(this::drop);
	}

	/** Конец тика: обо всех блоках движку уже рассказали. */
	void end() {
		if (!touched.isEmpty()) {
			touched.forEach(cell -> {
				BlockPos pos = BlockPos.of(cell);
				if (hollow(pos)) {
					at(pos).forEach(link -> lose(link, Loss.UNHOOKED));
				}
			});
			touched.clear();
		}
		if (!pending.isEmpty()) {
			for (Link link : List.copyOf(pending)) {
				if (stale(link.a) || stale(link.b)) {
					lose(link, Loss.UNHOOKED);
				} else {
					put(link);
				}
			}
			pending.clear();
		}
		farewell();
	}

	/** Не пропал ли блок, пока конец ждал. Что в незагруженном чанке, узнать нельзя. */
	private boolean stale(Anchor end) {
		return !end.air() && level.isLoaded(end.cell()) && hollow(end.cell());
	}

	// движок

	/** Движок, готовый отвечать; {@code null} — конструкций ещё не было. */
	@Nullable EngineWorld engine() {
		return constructs.engine();
	}

	Orders orders() {
		return constructs.orders();
	}

	/** Сколько шагов сделал движок. */
	long steps() {
		return constructs.physics().head().tick;
	}
}
