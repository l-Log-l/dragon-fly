package dev.dragonfly.construct;

import dev.dragonfly.Tuning;
import dev.dragonfly.block.BlockBook;
import dev.dragonfly.block.Fluids;
import dev.dragonfly.engine.protocol.Moved;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.engine.protocol.Pose;
import dev.dragonfly.entity.Figure;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.BrushableBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Конструкция на сервере: её чанки во дворе держит билет, тело живёт в движке. */
public final class ServerConstruct extends Construct {
	/** За столько тиков до сервера доходит то, что игрок видел у себя. */
	private static final int MEMORY = 40;
	/** Через столько тиков падает песок, оставшийся без опоры: как в игре. */
	private static final int SPILL = 2;

	/** Имя, которое переживает перезапуск; {@link #id} новый при каждой загрузке. */
	public final UUID uuid;
	private final ServerLevel level;

	/** Чанки двора, на которые взят билет: с её блоками и те, к краю которых блоки подошли вплотную. */
	private final LongOpenHashSet columns = new LongOpenHashSet();
	/** Кто её видит и какие её чанки уже отданы ему на отправку. */
	final Map<ServerPlayer, LongOpenHashSet> watchers = new HashMap<>();

	private Vec3 velocity = Vec3.ZERO;
	private Vec3 spin = Vec3.ZERO;
	private float mass;
	private @Nullable Vec3 center;
	private boolean asleep;
	/** Летела и не сдвинулась: ждёт, пока загрузится мир вокруг. Скорость при ней, а время её стоит, и для тех, кто на ней, тоже. */
	private boolean waits;
	/** Какой стороной вверх она была в прошлом тике. */
	private @Nullable Direction up;
	/** Самая большая скорость её края за последние {@link #MEMORY} тиков, блоков за тик, и когда это было. */
	private double rush;
	private long rushed;
	/** Её позы за последние {@link #MEMORY} тиков, по кругу, и сколько их записано; {@code null} — никто не спрашивал. */
	private Frame @Nullable [] trail;
	private int trailed;
	/** Когда о них спросили в последний раз. */
	private long asked;
	/** Живёт ли она вместе с миром вокруг. Иначе её только видно: стоит, где стояла, и ничего в ней не тикает, как и в чанках рядом. */
	private boolean live;
	/** Сколько осмотров подряд она никому не нужна. */
	int lonely;
	/** До этого тика её ждёт тот, кто позвал. */
	long called;
	/** Чанки мира под ней, на которые взят билет, и какой она была, когда их брали. */
	LongOpenHashSet hull = new LongOpenHashSet();
	@Nullable Frame hullFrame;
	@Nullable AABB hullBox;

	/** Сдвинулась ли с прошлой рассылки. */
	boolean moved = true;
	/** Есть ли её тело в движке. */
	private boolean embodied;
	/** Нет ли её уже самой: села, рассыпалась или легла на диск. */
	private boolean removed;
	/** Что велели телу, пока его ещё нет. */
	private final List<Consumer<Orders>> waiting = new ArrayList<>();
	/** Запись, из которой её поднимают; {@code null}, когда тело уже есть. */
	Ledger.@Nullable Entry saved;
	/** Какой корпус описан в {@link #rooms()}, по счёту движка; 0 — ещё никакой. */
	private int fitted;
	/** Есть ли жидкость вокруг неё или внутри. */
	private boolean soaked;
	/** Секции, где отсеки сменились, а игроки об этом ещё не знают. */
	LongSet refitted = LongSets.EMPTY_SET;
	/** Отсеки, о которых движку напомнили, а он ещё не ответил. */
	private @Nullable List<Ledger.Hold> kept;
	/** Номер конструкции, от которой она отвалилась в этом тике; 0 — ни от какой. */
	long from;
	/** Садится ли она сейчас. */
	@Nullable Landing landing;
	/** Кто её держит грави-пушкой. */
	@Nullable Grip grip;
	/** Закреплена ли она там, где висит, и сменилось ли что-нибудь из этого с тех пор, как рассказали игрокам. */
	boolean pinned, regripped;
	/** Волна, которая сейчас по ней идёт, с какого она тика и стоит ли на это время сама конструкция. */
	@Nullable Wave wave;
	long waved;
	boolean stays;
	/** Кого из её блоков достала вода. */
	final Tide tide;

	ServerConstruct(ServerLevel level, UUID uuid, long id, int plot, Frame frame) {
		super(level, id, plot, frame);
		this.level = level;
		this.uuid = uuid;
		tide = new Tide(this);
	}

	@Override
	public ServerLevel level() {
		return level;
	}

	@Override
	protected @Nullable LevelChunk chunk(int x, int z) {
		return level.getChunkSource().getChunkNow(x, z);
	}

	/** Скорость центра масс, блоков в секунду. */
	public Vec3 velocity() {
		return velocity;
	}

	/** Угловая скорость, радиан в секунду, в осях мира. */
	public Vec3 spin() {
		return spin;
	}

	/** Масса блоков, кг; 0 — движок её ещё не взвесил. */
	public float mass() {
		return mass;
	}

	/** Масса вместе с тем, что натекло внутрь, кг. */
	double weight() {
		double all = mass;
		for (Rooms.Fill fill : rooms().fills()) {
			all += fill.water() * Fluids.density(fill.fluid());
		}
		return all;
	}

	/** Наибольшая длина, по диагонали, блоков. */
	double size() {
		return Math.max(box().getMinPosition().distanceTo(box().getMaxPosition()), 1);
	}

	/** Закреплена ли она там, где висит. */
	public boolean pinned() {
		return pinned;
	}

	@Override
	public boolean carried() {
		return grip != null;
	}

	@Override
	public boolean carriedBy(Entity entity) {
		return grip != null && grip.player == entity;
	}

	/** Центр масс в осях конструкции, от её нуля; пока движок его не назвал — середина коробки. */
	public Vec3 center() {
		return center == null ? box().getCenter() : center;
	}

	/** Новый тик: где она теперь, скажет движок. Промолчит — она не сдвинулась. */
	void pause() {
		if (trail != null) {
			if (level.getGameTime() - asked > MEMORY) {
				trail = null;
			} else {
				trail[trailed++ % MEMORY] = frame();
			}
		}
		waits = flies();
		advance(frame());
	}

	private boolean flies() {
		return !asleep && !(velocity.equals(Vec3.ZERO) && spin.equals(Vec3.ZERO));
	}

	@Override
	public double pace() {
		return waits ? 0 : 1;
	}

	@Override
	public Vec3 speed(Vec3 at) {
		return waits ? speedNow(at) : super.speed(at);
	}

	@Override
	public Vec3 speedNow(Vec3 at) {
		Vec3 middle = center();
		return velocity.add(spin.cross(at.subtract(frame().out(middle.x, middle.y, middle.z)))).scale(1 / 20.0);
	}

	/** Как быстро недавно двигалось самое быстрое её место, блоков за тик. */
	public double rush() {
		return level.getGameTime() - rushed > MEMORY ? 0 : rush;
	}

	/**
	 * Где она была {@code ticks} тиков назад: игрок видит её с опозданием. Помнит она это, только пока об этом спрашивают.
	 *
	 * @return {@code null} — ещё не помнит
	 */
	public @Nullable Frame past(int ticks) {
		asked = level.getGameTime();
		if (trail == null) {
			trail = new Frame[MEMORY];
			trailed = 0;
		}
		int back = Math.min(ticks, MEMORY);
		return back <= 0 ? frame() : back > trailed ? null : trail[(trailed - back) % MEMORY];
	}

	@Override
	public boolean asleep() {
		return asleep;
	}

	void motion(Vec3 velocity, Vec3 spin) {
		this.velocity = velocity;
		this.spin = spin;
	}

	/** Она — кусок этой: каждый его блок летит, как летел, вокруг той же точки. Где середина у него самого, скажет движок. */
	void inherit(ServerConstruct whole) {
		motion(whole.velocity, whole.spin);
		center = whole.center();
	}

	// чанки двора

	/** Занимает столбец: пока он занят, чанк загружен. */
	void take(long column) {
		if (columns.add(column)) {
			int x = ChunkPos.getX(column), z = ChunkPos.getZ(column);
			level.getChunkSource().addTicketWithRadius(Tickets.YARD, new ChunkPos(x, z), Tickets.RADIUS);
			if (live) {
				level.getChunkSource().addTicketWithRadius(Tickets.LIVE, new ChunkPos(x, z), Tickets.RADIUS);
			}
		}
	}

	/** Чанки, которые нужны блоку: его собственный и соседний, если блок стоит у самого края. */
	static void reach(LongSet columns, int x, int z) {
		int column = x >> 4, row = z >> 4;
		columns.add(ChunkPos.asLong(column, row));
		if ((x & 15) == 0) {
			columns.add(ChunkPos.asLong(column - 1, row));
		} else if ((x & 15) == 15) {
			columns.add(ChunkPos.asLong(column + 1, row));
		}
		if ((z & 15) == 0) {
			columns.add(ChunkPos.asLong(column, row - 1));
		} else if ((z & 15) == 15) {
			columns.add(ChunkPos.asLong(column, row + 1));
		}
	}

	public boolean live() {
		return live;
	}

	@Override
	public boolean frozen() {
		return !live;
	}

	void live(boolean now) {
		if (live == now) {
			return;
		}
		live = now;
		for (long column : columns) {
			if (now) {
				level.getChunkSource().addTicketWithRadius(Tickets.LIVE, new ChunkPos(column), Tickets.RADIUS);
			} else {
				level.getChunkSource().removeTicketWithRadius(Tickets.LIVE, new ChunkPos(column), Tickets.RADIUS);
			}
		}
	}

	/** Её больше нет: чанки двора ей не нужны. */
	void release() {
		removed = true;
		live(false);
		for (long column : columns) {
			level.getChunkSource().removeTicketWithRadius(Tickets.YARD, new ChunkPos(column), Tickets.RADIUS);
		}
		columns.clear();
	}

	public LongSet columns() {
		return columns;
	}

	/** Загружены ли все её чанки. */
	boolean loaded() {
		for (long column : columns) {
			if (chunk(ChunkPos.getX(column), ChunkPos.getZ(column)) == null) {
				return false;
			}
		}
		return true;
	}

	/** Загружено ли всё: и её чанки, и те, кто в них лежит, и мир под ней. */
	boolean arrived() {
		for (long column : columns) {
			if (!level.areEntitiesLoaded(column)) {
				return false;
			}
		}
		for (long column : hull) {
			if (!level.areEntitiesLoaded(column)) {
				return false;
			}
		}
		return loaded();
	}

	// блоки

	@Override
	protected void occupied(Orders orders, SectionPos at, int box, boolean first) {
		LongOpenHashSet needed = new LongOpenHashSet(5);
		reach(needed, at.minBlockX() + (box & 15), at.minBlockZ() + (box >> 8 & 15));
		reach(needed, at.minBlockX() + (box >> 12 & 15), at.minBlockZ() + (box >> 20 & 15));
		needed.forEach(this::take);
		if (first) {
			ServerConstructs.protect(level, at, orders, id, section(at), true);
		}
	}

	@Override
	public void changed(long section) {
		super.changed(section);
		tide.changed(section);
	}

	@Override
	protected void changedColumn(int chunkX, int chunkZ) {
		super.changedColumn(chunkX, chunkZ);
		for (int y = level.getMinSectionY(); y <= level.getMaxSectionY(); y++) {
			tide.changed(SectionPos.asLong(chunkX, y, chunkZ));
		}
	}

	/** Клетки двора с её блоками. Текущая вода не в счёт: она лишь след источника. */
	public LongOpenHashSet cells() {
		LongOpenHashSet cells = new LongOpenHashSet();
		each(state -> !state.isAir() && !runs(state), (pos, state) -> cells.add(pos.asLong()));
		return cells;
	}

	/** Перебирает такие её блоки. */
	private void each(Predicate<BlockState> which, BiConsumer<BlockPos, BlockState> then) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (long key : occupied()) {
			SectionPos at = SectionPos.of(key);
			LevelChunk chunk = chunk(at.x(), at.z());
			LevelChunkSection section = chunk == null ? null : chunk.getSection(level.getSectionIndexFromSectionY(at.y()));
			if (section == null || !section.maybeHas(which)) {
				continue;
			}
			for (int i = 0; i < 4096; i++) {
				BlockState state = section.getBlockState(i & 15, i >> 8, i >> 4 & 15);
				if (which.test(state)) {
					then.accept(pos.set(at.minBlockX() + (i & 15), at.minBlockY() + (i >> 8), at.minBlockZ() + (i >> 4 & 15)), state);
				}
			}
		}
	}

	/** Она опрокинулась: на чём лежал песок, то теперь у него сбоку или над головой. Каждый такой блок сам решит, падать ли ему. */
	private void spill() {
		each(state -> state.getBlock() instanceof FallingBlock || state.getBlock() instanceof BrushableBlock,
				(pos, state) -> level.scheduleTick(pos.immutable(), state.getBlock(), SPILL));
	}

	/** Сменилось, что в ней под защитой. */
	void protect(Orders orders) {
		for (long key : occupied()) {
			SectionPos at = SectionPos.of(key);
			ServerConstructs.protect(level, at, orders, id, section(at), false);
		}
	}

	/** Перечитать всё: тела в движке ещё нет или движок сменился. */
	void changedAll() {
		for (long column : columns) {
			changedColumn(ChunkPos.getX(column), ChunkPos.getZ(column));
		}
	}

	@Override
	protected void tell(Orders orders, BlockBook book) {
		if (!hasNews()) {
			return;
		}
		if (embodied) {
			super.tell(orders, book);
			return;
		}
		orders.body(id, true, frame().pose());
		embodied = true;
		if (saved != null) {
			kept = saved.holds();
			saved = null;
		}
		super.tell(orders, book);
		if (kept != null) {
			// сначала — где сухо: налить можно только в отсек, а пробитый держится одной памятью
			kept.forEach(hold -> hold.dry().forEach(part -> orders.dry(id, part.at().getX(), part.at().getY(), part.at().getZ(), part.mask())));
		}
		// скорость — у центра масс, а он на месте, только когда есть блоки
		orders.motion(id, (float) velocity.x, (float) velocity.y, (float) velocity.z, (float) spin.x, (float) spin.y, (float) spin.z);
		if (kept != null) {
			kept.stream().filter(hold -> hold.water() > 0)
					.forEach(hold -> orders.pour(id, hold.cell().getX(), hold.cell().getY(), hold.cell().getZ(), Fluids.kind(hold.fluid()), hold.water()));
		}
		waiting.forEach(what -> what.accept(orders));
		waiting.clear();
		if (held()) {
			orders.hold(id, true);
		}
		if (grip != null) {
			orders.gentle(id, true);
		}
	}

	/** Держать ли её тело на месте: мир вокруг замер, по ней ещё идёт волна, она закреплена или остановлены все. Посадить можно и тогда. */
	boolean held() {
		return !live || stays || pinned || landing == null && !Tuning.MOVE.get();
	}

	/**
	 * Приказ её телу. Толкнуть могут и в тот же тик, что собрали, когда движок о ней ещё не знает: тогда — как только узнает. А могут и ту,
	 * которой больше нет: тогда приказывать некому.
	 */
	void order(Orders orders, Consumer<Orders> what) {
		if (removed) {
			return;
		}
		if (embodied) {
			what.accept(orders);
		} else {
			waiting.add(what);
		}
	}

	/** Что о ней записать на диск; {@code null} — она ещё не родилась. */
	Ledger.@Nullable Entry entry() {
		return embodied ? new Ledger.Entry(uuid, plot, frame().pose(), velocity, spin, box(), List.copyOf(columns), holds(), pinned) : saved;
	}

	private List<Ledger.Hold> holds() {
		return kept != null ? kept : soaked ? rooms().holds() : List.of();
	}

	/** Не осталось ли от неё ни одного блока. */
	boolean gone() {
		return embodied && hollow();
	}

	/** В мире ли она: загружена, и движок о ней знает. */
	public boolean embodied() {
		return embodied;
	}

	/** Тела в движке больше нет: оно убрано или движок сменился. */
	void disembody() {
		if (embodied) {
			kept = holds();
		}
		embodied = false;
		fitted = 0;
		if (landing != null) {
			landing.lost();
		}
		if (grip != null) {
			grip.lost();
		}
		forgetBlocks();
		changedAll();
	}

	/** @return сменился ли её корпус: какие в нём теперь отсеки, надо спросить */
	boolean moved(Moved now) {
		velocity = new Vec3(now.velocityX, now.velocityY, now.velocityZ);
		spin = new Vec3(now.spinX, now.spinY, now.spinZ);
		mass = now.mass;
		center = new Vec3(Pose.blocks(now.centerX), Pose.blocks(now.centerY), Pose.blocks(now.centerZ));
		asleep = now.asleep;
		moved = true;
		Frame next = Frame.of(now.pose);
		waits = flies() && next.same(frame());
		if (!next.same(frame())) {
			advance(next);
		}
		Direction above = Figure.up(this);
		if (up != null && up != above) {
			spill();
		}
		up = above;
		double fastest = (velocity.length() + spin.length() * Math.hypot(Math.hypot(box().getXsize(), box().getYsize()), box().getZsize())) / 20;
		if (fastest >= rush()) {
			rush = fastest;
			rushed = level.getGameTime();
		}
		kept = null;
		soaked = now.soaked;
		rooms().fill(List.of());
		if (now.hull == fitted) {
			return false;
		}
		if (soaked) {
			fitted = now.hull;
			return true;
		}
		// какие у неё отсеки теперь, на сухом месте никому не важно, но и прежним верить больше нельзя: дом мог разбиться
		fitted = 0;
		fit(Rooms.NONE);
		return false;
	}

	/** Корпус у неё теперь такой. */
	void fit(Rooms now) {
		LongSet unlike = now.unlike(rooms());
		if (!unlike.isEmpty()) {
			unlike.addAll(refitted);
			refitted = unlike;
		}
		rooms(now);
	}
}
