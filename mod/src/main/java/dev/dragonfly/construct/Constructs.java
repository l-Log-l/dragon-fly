package dev.dragonfly.construct;

import dev.dragonfly.engine.EngineWorld;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.entity.Figure;
import dev.dragonfly.entity.Visit;
import dev.dragonfly.entity.Walking;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceLinkedOpenHashSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.ToIntBiFunction;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Конструкции одного измерения: по номеру, по месту во дворе и по месту в мире. */
public abstract class Constructs<C extends Construct> {
	private static final Comparator<Construct> OLDER = Comparator.comparingLong(construct -> construct.id);

	private final Long2ObjectLinkedOpenHashMap<C> byId = new Long2ObjectLinkedOpenHashMap<>();
	private final Map<UUID, C> byName = new HashMap<>();
	/** Меняется только целиком: чья это клетка двора, спрашивают и фоновые потоки. */
	private volatile Int2ObjectOpenHashMap<C> byPlot = new Int2ObjectOpenHashMap<>();
	private final Nests<C> nests = new Nests<>();
	/** Кто есть над каждым столбцом чанков мира. Существ рядом с конструкциями немного, остальным хватает одного взгляда сюда. */
	private final Long2ObjectOpenHashMap<List<C>> byColumn = new Long2ObjectOpenHashMap<>();
	/** Чьи блоки сменились, а движку об этом ещё не сказали. */
	private final Set<C> stale = new ReferenceLinkedOpenHashSet<>();
	/** Последний столбец, о котором спрашивали, и кто над ним: об одном и том же спрашивают много раз подряд. */
	private long asked;
	private @Nullable List<C> answer;
	/** Кто сейчас в гостях во дворе: почти всегда никто. */
	private final List<Visit> visits = new ArrayList<>(2);
	/** Поток этого мира; {@code null} — мир чужой. Остальным потокам видно только то, что меняется целиком. */
	private final @Nullable Thread thread;
	/** Что поиск пути видел вокруг. */
	private Shore.@Nullable Memory memory;

	/** Миры этой программы, где есть конструкции: сервер и игрок живут в ней разными потоками, и у каждого они свои. Меняется только целиком. */
	private static volatile Constructs<?>[] inhabited = {};
	/** Потоки миров: такой знает только свою сторону, даже если у другой конструкция ещё есть. */
	private static final Set<Thread> KEEPERS = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

	/** Для чужих миров — тех, что моды заводят для своих нужд: в них конструкций не бывает. */
	private static final Constructs<Construct> NONE = new Constructs<>(null) {
		@Override
		public @Nullable EngineWorld engine() {
			return null;
		}
	};

	protected Constructs(@Nullable Level level) {
		thread = level == null ? null : level.thread;
		if (thread != null) {
			KEEPERS.add(thread);
		}
	}

	/** Конструкции этого мира, на сервере или у клиента. */
	public static Constructs<? extends Construct> of(Level level) {
		return level instanceof Holder holder ? holder.dragonfly$constructs() : NONE;
	}

	/** Конструкция, которой принадлежит блок двора. {@code null} — это обычный блок мира. */
	public static @Nullable Construct at(Level level, BlockPos pos) {
		return Yard.contains(pos) ? of(level).at(pos.getX(), pos.getZ()) : null;
	}

	/** Конструкция, внутри места которой эта точка двора. */
	public static @Nullable Construct at(Level level, double x, double z) {
		return Yard.contains(x) ? of(level).at(Mth.floor(x), Mth.floor(z)) : null;
	}

	/** Место двора — где оно в мире. Остальные места и так в мире. */
	public static Vec3 toWorld(Level level, double x, double y, double z) {
		Construct construct = at(level, x, z);
		return construct == null ? new Vec3(x, y, z) : construct.toWorld(x, y, z);
	}

	public static Vec3 toWorld(Level level, Vec3 at) {
		return Yard.contains(at.x) ? toWorld(level, at.x, at.y, at.z) : at;
	}

	/** То же место той же мерой, что и {@code to}: в мире или во дворе его конструкции. */
	public static Vec3 beside(Level level, Vec3 at, Vec3 to) {
		if (!Yard.apart(at.x, at.z, to.x, to.z)) {
			return at;
		}
		Construct construct = at(level, to.x, to.z);
		Vec3 world = toWorld(level, at);
		return construct == null ? world : construct.toYard(world);
	}

	/** Одно место всеми мерами: сначала как его назвали, потом в мире и во дворе каждой конструкции не дальше {@code reach} блоков от него. */
	public static void everywhere(Level level, Vec3 at, double reach, Consumer<Vec3> then) {
		then.accept(at);
		Construct home = at(level, at.x, at.z);
		Vec3 world = at;
		if (home != null) {
			world = home.toWorld(at);
			then.accept(world);
		}
		for (Construct construct : of(level).near(AABB.ofSize(world, reach * 2, reach * 2, reach * 2))) {
			if (construct != home) {
				then.accept(construct.toYard(world));
			}
		}
	}

	/** Клетка мира, в которой сейчас эта клетка двора. Остальные и так в мире. */
	public static BlockPos place(Level level, BlockPos pos) {
		return Yard.contains(pos) ? BlockPos.containing(toWorld(level, Vec3.atCenterOf(pos))) : pos;
	}

	/** Куда из этой клетки падают. У конструкции, которая лежит на боку или вверх дном, низ двора смотрит в стену или в небо. */
	public static Direction down(Level level, BlockPos pos) {
		Construct construct = at(level, pos);
		return construct == null ? Direction.DOWN : Figure.up(construct).getOpposite();
	}

	/** Клетка, которая на самом деле под этой. */
	public static BlockPos under(Level level, BlockPos pos) {
		return pos.relative(down(level, pos));
	}

	/** Квадрат расстояния между местами, одно из которых во дворе, а другое в мире. */
	public static double across(Level level, double x, double y, double z, double toX, double toY, double toZ) {
		return toWorld(level, x, y, z).distanceToSqr(toWorld(level, toX, toY, toZ));
	}

	// когда мир не назван: места двора не повторяются, и чьё оно, видно и так

	/** Чьё это место двора; {@code null} — ничьё. */
	private static @Nullable Construct owner(double x, double z) {
		int cellX = Mth.floor(x), cellZ = Mth.floor(z);
		Thread asks = Thread.currentThread();
		Construct others = null;
		for (Constructs<?> one : inhabited) {
			Construct construct = others == null || one.thread == asks ? one.at(cellX, cellZ) : null;
			if (construct != null && one.thread == asks) {
				return construct;
			}
			others = construct != null ? construct : others;
		}
		// рабочему потоку мода годится любая сторона: сервер и игрок видят её в разных местах, но рядом
		return others == null || KEEPERS.contains(asks) ? null : others;
	}

	/** Где в мире это место. {@code null} — его конструкции уже нет. */
	public static @Nullable Vec3 anywhere(double x, double y, double z) {
		Construct construct = Yard.contains(x) ? owner(x, z) : null;
		return construct != null ? construct.toWorld(x, y, z) : Yard.contains(x) ? null : new Vec3(x, y, z);
	}

	/**
	 * Квадрат расстояния между местами, которые меряются разными мерками.
	 *
	 * @param far что насчитала игра: так и останется, если одной из конструкций уже нет
	 */
	public static double apart(double far, double x, double y, double z, double toX, double toY, double toZ) {
		Vec3 from = anywhere(x, y, z), to = anywhere(toX, toY, toZ);
		return from == null || to == null ? far : from.distanceToSqr(to);
	}

	/** Сколько между ними клеток, — на той сетке, где меньше: соседние клетки мира повёрнутый корабль разводит по диагонали. */
	public static int steps(int far, Vec3i from, Vec3i to, ToIntBiFunction<Vec3i, Vec3i> count) {
		Vec3 start = anywhere(from.getX() + 0.5, from.getY() + 0.5, from.getZ() + 0.5), end = anywhere(to.getX() + 0.5, to.getY() + 0.5, to.getZ() + 0.5);
		if (start == null || end == null) {
			return far;
		}
		int least = count.applyAsInt(BlockPos.containing(start), BlockPos.containing(end));
		if (Yard.contains(from.getX())) {
			least = Math.min(least, count.applyAsInt(from, BlockPos.containing(owner(from.getX(), from.getZ()).toYard(end))));
		}
		if (Yard.contains(to.getX())) {
			least = Math.min(least, count.applyAsInt(BlockPos.containing(owner(to.getX(), to.getZ()).toYard(start)), to));
		}
		return least;
	}

	/** В этом мире сменился блок: обычный или во дворе. */
	public void changed(BlockPos pos, BlockState now) {
		C construct = Yard.contains(pos) ? at(pos.getX(), pos.getZ()) : null;
		if (construct != null) {
			construct.changed(pos, now);
			stale.add(construct);
		}
	}

	/** Сменились ли у неё блоки, о которых движок ещё не слышал. */
	boolean unsaid(C construct) {
		return stale.contains(construct);
	}

	/** Рассказывает движку, что сменилось в этой конструкции. */
	protected void tell(C construct) {
		stale.remove(construct);
	}

	/** Чтобы на сломанном блоке никто не стоял, а рождённое на его месте не выталкивало: вопросы видят блоки такими, какие они сейчас. */
	protected void renew() {
		while (!stale.isEmpty()) {
			tell(stale.iterator().next());
		}
	}

	/** Движок, готовый отвечать; {@code null} — конструкций ещё не было. */
	public abstract @Nullable EngineWorld engine();

	/** Куда писать приказы. У клиента — {@code null}: он ничего не двигает. */
	public @Nullable Orders orders() {
		return null;
	}

	/** Ход существ среди этих конструкций; {@code null} — мир чужой. */
	public @Nullable Walking walking() {
		return null;
	}

	/**
	 * Свет в клетке с точки зрения самой игры: растут ли растения, появятся ли монстры, темнеют ли края экрана.
	 *
	 * @param light сколько его здесь без конструкций
	 */
	public int brightness(LightLayer layer, BlockPos pos, int light) {
		return light;
	}

	/** То же, что ярче — лампы или небо. {@code dark} — на сколько оно темнее дневного. */
	public int brightness(BlockPos pos, int dark, int light) {
		return light;
	}

	/** Приписан к {@code Level}. */
	public interface Holder {
		Constructs<? extends Construct> dragonfly$constructs();
	}

	Shore.Memory memory() {
		return Thread.currentThread() == thread ? memory = Shore.memory(memory) : new Shore.Memory();
	}

	/** Существа этого мира, которые сейчас стоят во дворе. */
	public List<Visit> visits() {
		return visits;
	}

	public boolean isEmpty() {
		return byId.isEmpty();
	}

	public Collection<C> all() {
		return byId.values();
	}

	public @Nullable C get(long id) {
		return byId.get(id);
	}

	/** По имени, которое переживает перезапуск. */
	public @Nullable C find(UUID uuid) {
		return byName.get(uuid);
	}

	public @Nullable C at(int x, int z) {
		return byPlot.get(Yard.plot(x, z));
	}

	public @Nullable C onPlot(int plot) {
		return byPlot.get(plot);
	}

	protected void add(C construct) {
		if (byId.isEmpty()) {
			inhabit(true);
		}
		byId.put(construct.id, construct);
		byName.put(construct.uuid, construct);
		Int2ObjectOpenHashMap<C> plots = byPlot.clone();
		plots.put(construct.plot, construct);
		byPlot = plots;
		track(construct);
	}

	protected void remove(C construct) {
		byId.remove(construct.id);
		byName.remove(construct.uuid, construct);
		Int2ObjectOpenHashMap<C> plots = byPlot.clone();
		plots.remove(construct.plot);
		byPlot = plots;
		stale.remove(construct);
		nests.leave(construct);
		unlist(construct);
		if (byId.isEmpty()) {
			inhabit(false);
		}
	}

	/** Есть ли здесь теперь конструкции. */
	protected final void inhabit(boolean now) {
		synchronized (Constructs.class) {
			Stream<Constructs<?>> others = Arrays.stream(inhabited).filter(one -> one != this);
			inhabited = (now ? Stream.concat(others, Stream.of(this)) : others).toArray(Constructs<?>[]::new);
		}
	}

	/** Звать, когда конструкция сдвинулась или выросла. */
	protected void track(C construct) {
		nests.settle(construct);
		AABB box = construct.bounds();
		int lowX = Mth.floor(box.minX) >> 4, lowZ = Mth.floor(box.minZ) >> 4, highX = Mth.floor(box.maxX) >> 4, highZ = Mth.floor(box.maxZ) >> 4;
		if (lowX == construct.columnLowX && lowZ == construct.columnLowZ && highX == construct.columnHighX && highZ == construct.columnHighZ) {
			return;
		}
		unlist(construct);
		construct.columnLowX = lowX;
		construct.columnLowZ = lowZ;
		construct.columnHighX = highX;
		construct.columnHighZ = highZ;
		for (int x = lowX; x <= highX; x++) {
			for (int z = lowZ; z <= highZ; z++) {
				byColumn.computeIfAbsent(ChunkPos.asLong(x, z), key -> new ArrayList<>(2)).add(construct);
			}
		}
		answer = null;
	}

	private void unlist(C construct) {
		for (int x = construct.columnLowX; x <= construct.columnHighX; x++) {
			for (int z = construct.columnLowZ; z <= construct.columnHighZ; z++) {
				long key = ChunkPos.asLong(x, z);
				List<C> here = byColumn.get(key);
				if (here != null && here.remove(construct) && here.isEmpty()) {
					byColumn.remove(key);
				}
			}
		}
		construct.columnHighX = Integer.MIN_VALUE;
		answer = null;
	}

	/** Ответ чужому потоку. Таблицы мира правит его поток, поэтому чужой перебирает всех сам: их немного, а он здесь редкий гость. */
	private List<C> search(Predicate<AABB> fits) {
		List<C> found = new ArrayList<>(2);
		for (C construct : byPlot.values()) {
			if (fits.test(construct.bounds())) {
				found.add(construct);
			}
		}
		return found;
	}

	/** Конструкции, которые могут быть над этой точкой мира, под ней или в ней самой: они задевают тот же столбец чанков. */
	public List<C> over(double x, double z) {
		if (byId.isEmpty()) {
			return Collections.emptyList();
		}
		if (Thread.currentThread() != thread) {
			return search(box -> box.minX <= x && x <= box.maxX && box.minZ <= z && z <= box.maxZ);
		}
		long key = ChunkPos.asLong(Mth.floor(x) >> 4, Mth.floor(z) >> 4);
		if (answer == null || asked != key) {
			List<C> here = byColumn.get(key);
			asked = key;
			answer = here == null ? Collections.emptyList() : here;
		}
		return answer;
	}

	/** Конструкции, внутри коробок которых может быть эта точка мира. */
	public List<C> about(double x, double y, double z) {
		return Thread.currentThread() == thread ? nests.about(x, y, z) : search(box -> box.contains(x, y, z));
	}

	/** Задевает ли эта коробка мира коробку хоть одной конструкции. */
	public boolean touches(AABB box) {
		return !near(box).isEmpty();
	}

	/** Конструкции, чью коробку задевает эта коробка мира, от старшей к младшей: ответ не зависит от того, кто когда куда переехал. */
	public List<C> near(AABB box) {
		if (byId.isEmpty()) {
			return Collections.emptyList();
		}
		List<C> found;
		if (Thread.currentThread() == thread) {
			List<C> here = found = new ArrayList<>(4);
			nests.near(box, construct -> {
				if (construct.frame().in(box).intersects(construct.box())) {
					here.add(construct);
				}
			});
		} else {
			found = search(box::intersects);
			found.removeIf(construct -> !construct.frame().in(box).intersects(construct.box()));
		}
		if (found.size() > 1) {
			found.sort(OLDER);
		}
		return found;
	}
}
