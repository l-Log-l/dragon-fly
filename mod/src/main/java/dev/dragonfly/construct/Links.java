package dev.dragonfly.construct;

import dev.dragonfly.api.physics.Loss;
import dev.dragonfly.engine.EngineWorld;
import dev.dragonfly.engine.protocol.Bend;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.engine.protocol.Strung;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongConsumer;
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
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Шарниры и верёвки измерения. Помнит их игра — по клеткам, за которые они держатся, — а движок знает лишь о тех, кому сейчас есть с чем
 * работать. Остальные ждут: конструкция лежит на диске, обе половины шарнира пока стоят в мире или мир вдоль верёвки не загружен.
 *
 * <p>Связанные конструкции — одна компания: вместе живут, вместе ложатся на диск и вместе встают.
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
	/** Кому нужна конструкция на этом месте двора. */
	private final Int2ObjectOpenHashMap<List<Link>> plots = new Int2ObjectOpenHashMap<>();
	/** Кто под каким номером работает в движке. */
	private final Long2ObjectOpenHashMap<Link> working = new Long2ObjectOpenHashMap<>();
	/** Кого пора завести в движке, если там уже есть оба конца. */
	private final Set<Link> pending = new LinkedHashSet<>();
	/** Клетки, за которые кто-то держится, а блок там сменился. */
	private final LongOpenHashSet touched = new LongOpenHashSet();
	/** Места двора, чьи верёвки протянулись над другими чанками: держать их загруженными — дело этих конструкций. */
	private final IntOpenHashSet stretched = new IntOpenHashSet();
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
				if (link instanceof Cord cord) {
					cord.plots().intStream().filter(plot -> !known.test(plot)).forEach(cord::unbend);
				}
				index(link);
			}
		}
	}

	/** Все шарниры, какими они стали к этой минуте. */
	List<ServerJoint> joints() {
		remember();
		return only(ServerJoint.class).filter(joint -> !joint.passing).toList();
	}

	/** Все завязанные верёвки. */
	List<ServerRope> ropes() {
		return only(ServerRope.class).toList();
	}

	/** Все верёвки, и те, чей конец в руке. */
	List<Cord> cords() {
		return only(Cord.class).toList();
	}

	private <L extends Link> Stream<L> only(Class<L> kind) {
		return all.values().stream().filter(kind::isInstance).map(kind::cast);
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
		}
		link.plots().forEach(plot -> list(plots.computeIfAbsent(plot, key -> new ArrayList<>(1)), link));
		if (link instanceof Cord) {
			stretched.addAll(link.plots());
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
		}
		link.plots().forEach(plot -> plots.computeIfPresent(plot, (key, list) -> list.remove(link) && list.isEmpty() ? null : list));
		if (link instanceof Cord) {
			stretched.addAll(link.plots());
		}
	}

	@Nullable Link get(UUID uuid) {
		return all.get(uuid);
	}

	List<Link> at(BlockPos pos) {
		return List.copyOf(cells.getOrDefault(pos.asLong(), List.of()));
	}

	/** Кому нужна конструкция на этом месте двора: кто за неё держится, а верёвка может на ней и просто лежать. */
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
				link.plots().forEach(near -> {
					if (found.add(near)) {
						order.add(near);
					}
				});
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
		if (link.gone || link.handle != 0 || !link.fits(one, two)) {
			return;
		}
		// первая верёвка измерения сама и заводит движок, а новый движок никаких прежних номеров не знает
		Orders orders = orders();
		link.handle = handles.next();
		working.put(link.handle, link);
		link.put(orders, one, two);
	}

	static boolean ready(Anchor end, @Nullable ServerConstruct construct) {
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
			link.last(why);
			lift(link);
			link.gone = true;
			forget(link);
			pending.remove(link);
			farewells.add(new Farewell(link, why));
			save();
		}
	}

	/** Конец верёвки теперь держится за другое. */
	void hitch(Cord cord, int end) {
		if (cord.handle != 0 && cord.fits(on(cord.a.cell()), on(cord.b.cell()))) {
			orders().hitch(cord.handle, end, cord.tie(end));
		} else {
			lift(cord);
			pending.add(cord);
		}
	}

	/** Вместо одной верёвки — другая, а нить та же: завязали конец, который был в руке, или, наоборот, отвязали. */
	void swap(Cord from, Cord to) {
		to.links = this;
		to.handle = from.handle;
		to.kinks = from.kinks;
		to.tension = from.tension;
		to.strain = from.strain;
		to.watchers.addAll(from.watchers);
		to.told = from.told;
		forget(from);
		pending.remove(from);
		from.handle = 0;
		from.gone = true;
		farewells.add(new Farewell(from, Loss.UNHOOKED));
		index(to);
		if (to.handle != 0) {
			working.put(to.handle, to);
		}
		pending.add(to);
		save();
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

	/** Верёвка порвалась, и движок её уже убрал. */
	void torn(long handle) {
		snapped(handle);
	}

	/** Верёвка за этот шаг изменилась. Конструкции к этому мигу уже стоят на новых местах. */
	void strung(Strung now, List<Bend> bends) {
		if (!(working.get(now.cord) instanceof Cord cord)) {
			return;
		}
		List<Kink> kinks = new ArrayList<>(bends.size());
		for (Bend bend : bends) {
			ServerConstruct under = bend.body == 0 ? null : constructs.get(bend.body);
			if (bend.body == 0 || under != null) {
				kinks.add(Kink.of(bend, under == null ? Vec3i.ZERO : under.zero));
			}
		}
		IntSet was = cord.plots();
		cord.strung(now, kinks);
		IntSet plots = cord.plots();
		if (!plots.equals(was)) {
			// легла на ещё один корабль или сошла с него
			was.forEach(plot -> this.plots.computeIfPresent(plot, (key, list) -> list.remove(cord) && list.isEmpty() ? null : list));
			index(cord);
			stretched.addAll(was);
		}
		strays(cord);
	}

	/** Верёвка сдвинулась. */
	private void strays(Cord cord) {
		if (cord.strays()) {
			stretched.addAll(cord.plots());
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
		List<Link> moved = all.values().stream().filter(link -> link.rides(went)).toList();
		BoundingBox ship = moved.isEmpty() ? null : ashore(went, there);
		for (Link link : moved) {
			lift(link);
			forget(link);
			link.moved(went, there, ship);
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
		for (Link link : of(plot)) {
			if (link instanceof Cord cord && link.a.plot() != plot && link.b.plot() != plot) {
				// верёвка на ней только лежала
				lift(link);
				forget(link);
				cord.unbend(plot);
				index(link);
				pending.add(link);
			} else {
				lose(link, Loss.UNHOOKED);
			}
		}
	}

	/** Чанк мира уходит. Верёвку между двумя местами мира надо убрать раньше: движок тут же позвал бы его обратно, и так без конца. */
	void unloaded(ChunkPos chunk) {
		if (!working.isEmpty()) {
			cords().stream().filter(cord -> cord.handle != 0 && cord.plots().isEmpty() && cord.chunks().contains(chunk.toLong())).forEach(this::lift);
		}
	}

	/** Раз в секунду: не загрузился ли мир вокруг верёвок, которым не с чем было работать. */
	void look() {
		cords().stream().filter(cord -> cord.handle == 0).forEach(pending::add);
	}

	/** Чанки мира, над которыми протянулись верёвки этой конструкции. */
	void along(int plot, LongConsumer chunks) {
		for (Link link : plots.getOrDefault(plot, List.of())) {
			if (link instanceof Cord cord) {
				cord.chunks().forEach(chunks);
			}
		}
	}

	/** Есть ли вокруг верёвки всё, что ей нужно: корабли, которых она касается, а если таких нет — весь мир вдоль неё. */
	boolean around(Cord cord) {
		IntSet plots = cord.plots();
		if (plots.isEmpty()) {
			return cord.chunks().longStream().allMatch(chunk -> level.getChunkSource().getChunkNow(ChunkPos.getX(chunk), ChunkPos.getZ(chunk)) != null);
		}
		return plots.intStream().allMatch(plot -> {
			ServerConstruct ship = constructs.onPlot(plot);
			return ship != null && ship.embodied();
		});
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
				boolean hollow = hollow(pos);
				at(pos).stream().filter(link -> hollow || !link.reshaped(pos)).forEach(link -> lose(link, Loss.UNHOOKED));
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
		if (!stretched.isEmpty()) {
			stretched.forEach(plot -> {
				ServerConstruct ship = constructs.onPlot(plot);
				if (ship != null) {
					constructs.cover(ship);
				}
			});
			stretched.clear();
		}
	}

	/** Не пропал ли блок, пока конец ждал. Что в незагруженном чанке, узнать нельзя. */
	private boolean stale(Anchor end) {
		return !end.air() && level.isLoaded(end.cell()) && hollow(end.cell());
	}

	// где что

	/** Чей это блок; {@code null} — мира. */
	@Nullable ServerConstruct on(BlockPos cell) {
		return ServerConstructs.at(level, cell);
	}

	/** Где это место в мире. Если его корабль не загружен — до блока; {@code null} — о нём больше не помнят. */
	@Nullable Vec3 world(Vec3 at) {
		BlockPos cell = BlockPos.containing(at);
		if (!Yard.contains(cell)) {
			return at;
		}
		ServerConstruct ship = on(cell);
		BlockPos where = ship == null ? constructs.where(cell) : null;
		return ship != null ? ship.toWorld(at) : where != null ? Vec3.atCenterOf(where) : null;
	}

	Rigging rigging() {
		return constructs.rigging();
	}

	// движок

	/** Движок, готовый отвечать; {@code null} — конструкций ещё не было. */
	@Nullable EngineWorld engine() {
		return constructs.engine();
	}

	/** Куда писать приказы. Верёвка между двумя столбами работает и там, где конструкций ещё не было. */
	Orders orders() {
		return constructs.physicsNow().orders();
	}

	/** Рассказывает движку о земле, какая она сейчас. */
	void ground() {
		constructs.physicsNow().terrain().tell();
	}

	/** Сколько шагов сделал движок. */
	long steps() {
		return constructs.physics().head().tick;
	}
}
