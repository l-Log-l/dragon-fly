package dev.dragonfly.construct;

import dev.dragonfly.Tuning;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.ConstructEvents;
import dev.dragonfly.api.ConstructEvents.Origin;
import dev.dragonfly.api.ConstructEvents.Reason;
import dev.dragonfly.block.Fluids;
import dev.dragonfly.engine.EngineWorld;
import dev.dragonfly.engine.protocol.Filled;
import dev.dragonfly.engine.protocol.Mask;
import dev.dragonfly.engine.protocol.Moved;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.engine.protocol.Pose;
import dev.dragonfly.engine.protocol.Worked;
import dev.dragonfly.entity.Attached;
import dev.dragonfly.entity.Crew;
import dev.dragonfly.entity.Figure;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.entity.Stance;
import dev.dragonfly.entity.Walking;
import dev.dragonfly.lithium.Sleepers;
import dev.dragonfly.mixin.LevelAccessor;
import dev.dragonfly.net.RidePayload;
import dev.dragonfly.yard.Broom;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniondc;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Конструкции измерения на сервере: рождение, загрузка вместе с местностью, физика, рассылка игрокам. */
public final class ServerConstructs extends Constructs<ServerConstruct> implements AutoCloseable {
	private static final Logger LOG = LoggerFactory.getLogger("dragonfly/yard");
	private static final boolean LITHIUM = FabricLoader.getInstance().isModLoaded("lithium");
	/** Раз во сколько тиков смотреть, кто кому нужен. */
	private static final int LOOK = 20;
	/** Конструкция поднимается с диска чуть раньше, чем покажется на глаза, а ложится на диск чуть позже, чем скроется: блоков. */
	private static final double EARLY = 32, LATE = 64;
	/** Кто весь ниже дна мира на столько блоков, тот пропал: так же игра поступает с вещами. */
	private static final double VOID = 64;
	/** Столько осмотров подряд она должна быть никому не нужна. */
	private static final int PATIENCE = 5;
	/** Столько тиков она ждёт того, кто её позвал. */
	private static final int CALLED = 100;
	/** Чанки мира загружаются с таким запасом вокруг неё, блоков, и ещё на её путь за тик: рядом с ней летит тот, кто подпрыгнул. */
	private static final double MARGIN = 4;
	/** Пока она не сдвинулась дальше этого, чанки под ней те же. */
	private static final double STEP = 1;
	/** Столько тиков игрок может ещё присылать своё место на конструкции, которой уже нет. */
	private static final int REMEMBERED = 100;
	/** Сколько ждать света новой конструкции, нс, и до какого времени от начала тика — если это обломок. */
	private static final long LIGHT_WAIT = 100_000_000, WRECK_WAIT = 40_000_000;

	private final ServerLevel level;
	public final Storm storm;
	private final Handles handles = new Handles();
	private final Watching watching;
	private final Walking walking;
	private final Impacts impacts;
	private final Parting parting;
	private final Grips grips;
	private final Flesh flesh;
	private final Links links;
	private final Rigging rigging;
	/** Поднимаются с диска: их чанки ещё загружаются. */
	private final Set<ServerConstruct> arriving = new LinkedHashSet<>();
	/** Сколько конструкций держит каждый чанк мира. */
	private final Long2IntOpenHashMap hulls = new Long2IntOpenHashMap();
	/** Места двора, от которых на диске ещё ничего нет. Их спрашивают и потоки, загружающие чанки. */
	private final Set<Integer> untouched = ConcurrentHashMap.newKeySet();
	/** Появляется с первой конструкцией: измерения без них движку не стоят ничего. */
	private @Nullable Physics physics;
	private @Nullable Ledger ledger;
	/** Забраны ли итоги последнего шага. */
	private boolean settled;
	/** Когда начался этот тик, нс по часам {@link System#nanoTime}. */
	private long began;
	/** Осмотреться в ближайший же тик. */
	private boolean hurry;
	/** Записать на диск, какие есть конструкции: появилась новая или пропала старая. */
	private boolean record;
	/** Стоят ли все: {@link Tuning#MOVE}. */
	private boolean stopped = !Tuning.MOVE.get();
	/** Прямо сейчас переезжает {@link Cargo груз}: что игра обычно откладывает на потом, надо сделать сразу. */
	public boolean moving;
	/** Места двора, которые сейчас подметают, и те, что подмести не вышло: до следующего запуска их не трогают. */
	private final Set<Integer> swept = new HashSet<>();
	/** Стала блоками мира в этой позе. */
	private record Landed(Frame frame, long until) {
	}

	private final Long2ObjectOpenHashMap<Landed> landed = new Long2ObjectOpenHashMap<>();
	/** У кого в этом шаге сменился корпус, а какие в нём отсеки, движок ещё не сказал. */
	private final List<ServerConstruct> refitting = new ArrayList<>();
	/** Родившиеся в этом тике: им ещё считают свет. */
	private final List<ServerConstruct> newborn = new ArrayList<>();

	public ServerConstructs(ServerLevel level) {
		super(level);
		this.level = level;
		watching = new Watching(level, this);
		walking = new Walking(level, this);
		impacts = new Impacts(level, this);
		parting = new Parting(level, this);
		grips = new Grips(level, this);
		flesh = new Flesh(level, this, handles);
		links = new Links(level, this, handles);
		rigging = new Rigging(level, this, links);
		storm = new Storm(level);
	}

	public static ServerConstructs of(ServerLevel level) {
		return (ServerConstructs) ((Holder) level).dragonfly$constructs();
	}

	public static @Nullable ServerConstruct at(ServerLevel level, BlockPos pos) {
		return Yard.contains(pos) ? of(level).at(pos.getX(), pos.getZ()) : null;
	}

	/** Стоит ли этот блок на конструкции, а не в мире. */
	public static boolean aboard(BlockPos pos) {
		return Yard.contains(pos);
	}

	@Override
	public int brightness(LightLayer layer, BlockPos pos, int light) {
		return isEmpty() ? light : Sky.light(level, layer, pos, light);
	}

	@Override
	public int brightness(BlockPos pos, int dark, int light) {
		return isEmpty() ? light : Sky.light(level, pos, dark, light);
	}

	/** Физика измерения, если в нём есть хоть одна конструкция. */
	public @Nullable Physics physics() {
		return physics;
	}

	/** Шаг движка, о котором игрокам рассказали последним: всё, что в нём случилось, случается в игре сейчас. */
	public int step() {
		return watching.step();
	}

	Impacts impacts() {
		return impacts;
	}

	Parting parting() {
		return parting;
	}

	/** Кто что держит грави-пушкой. */
	public Grips grips() {
		return grips;
	}

	/** Существа глазами движка. */
	public Flesh flesh() {
		return flesh;
	}

	/** Кто с кем соединён. */
	Links links() {
		ledger();
		return links;
	}

	/** Верёвки в руках и всё, что с ними делают. */
	public Rigging rigging() {
		return rigging;
	}

	/** Моторы, чтобы её вести. */
	Tow tow(ServerConstruct construct) {
		return new Tow(this, construct, handles.next());
	}

	/** Ведёт её точку к этой цели; забудут позвать снова — отпустит. Кого несут грави-пушкой, того другим не отдают. */
	void lead(ServerConstruct construct, Vec3 at, Vec3 goal, @Nullable Quaterniondc turn, double push) {
		if (construct.pinned || construct.grip != null || construct.frozen() || !construct.embodied() || construct.mass() == 0 || !runs()) {
			return;
		}
		letGo(construct);
		if (construct.lead == null) {
			construct.lead = new Lead(tow(construct));
		}
		construct.lead.pull(at, goal, turn, push);
	}

	private void unlead(ServerConstruct construct) {
		if (construct.lead != null) {
			construct.lead.release();
			construct.lead = null;
		}
	}

	/** Эти моторы больше не нужны. */
	void untied(long joint) {
		handles.release(joint);
	}

	/** Сменилось, какие блоки под защитой: движку скажут заново. */
	public void protectionChanged() {
		if (physics != null) {
			physics.terrain().protect();
			all().forEach(construct -> construct.protect(physics.orders()));
		}
	}

	/**
	 * Спрашивает, что в этой секции под защитой, и говорит движку.
	 *
	 * @param body     чья она, 0 — мира
	 * @param at       её номер у движка
	 * @param shielded секции того же хозяина, где под защитой уже что-то есть
	 */
	public static void protect(ServerLevel level, SectionPos section, Orders orders, long body, SectionPos at, LongSet shielded) {
		Shield shield = new Shield(section);
		ConstructEvents.PROTECT.invoker().protect(level, section, shield);
		Mask mask = shield.mask();
		boolean had = mask == Mask.NONE ? shielded.remove(section.asLong()) : !shielded.add(section.asLong());
		if (had || mask != Mask.NONE) {
			orders.spare(body, at.x(), at.y(), at.z(), mask);
		}
	}

	Physics physicsNow() {
		if (physics == null) {
			physics = new Physics(level, this);
		}
		return physics;
	}

	private Ledger ledger() {
		if (ledger == null) {
			ledger = level.getDataStorage().computeIfAbsent(Ledger.TYPE);
			ledger.living = () -> all().stream().map(ServerConstruct::entry).filter(Objects::nonNull).toList();
			IntSet plots = new IntOpenHashSet();
			ledger.resting.values().forEach(entry -> plots.add(entry.plot()));
			links.load(ledger.joints.get(), plots::contains);
			links.load(ledger.ropes.get(), plots::contains);
			ledger.joints = links::joints;
			ledger.ropes = links::ropes;
		}
		return ledger;
	}

	/** Появилось или пропало что-то, о чём на диске должны узнать скоро. */
	void save() {
		ledger().setDirty();
		record = true;
	}

	/** Куда переехали блоки, которые помнят по координатам. */
	public Trail trail() {
		return ledger().trail;
	}

	// рождение и смерть

	/** Она появилась, и всё, что для этого делает основа, уже сделано: пора узнать модам. */
	void appeared(ServerConstruct construct, Origin origin) {
		if (construct.exists() && !construct.introduced) {
			construct.introduced = true;
			ConstructEvents.APPEARED.invoker().appeared(construct, origin);
		}
	}

	/** Её уже нет. */
	private void vanished(ServerConstruct construct, Reason reason) {
		if (construct.introduced) {
			construct.introduced = false;
			ConstructEvents.GONE.invoker().gone(construct, reason);
		}
	}

	/**
	 * Заводит пустую конструкцию на свободном месте двора. Прежде чем ставить туда блоки, надо дождаться её чанков ({@link #load}), а
	 * когда блоки стоят — показать её миру ({@link #tell}).
	 *
	 * @param plot место: {@link #freePlot}
	 * @param columns чанки двора, которые ей понадобятся, — номера от её нуля; см. {@link ServerConstruct#reach}
	 */
	ServerConstruct create(int plot, Frame frame, LongSet columns) {
		ServerConstruct construct = new ServerConstruct(level, UUID.randomUUID(), handles.next(), plot, frame);
		untouched.add(construct.plot);
		trail().vacate(plot);
		record = true;
		construct.live(true);
		for (long column : columns) {
			construct.take(ChunkPos.asLong((construct.zero.getX() >> 4) + ChunkPos.getX(column), (construct.zero.getZ() >> 4) + ChunkPos.getZ(column)));
		}
		add(construct);
		return construct;
	}

	/**
	 * Ждёт её чанков, не отпуская сервер, — как сама игра, когда ей прямо сейчас нужен чанк. Пустые готовы через 3–5 мс, сколько бы
	 * конструкций ни завели разом: ждут не работу, а очередь к другим потокам.
	 */
	void load(ServerConstruct construct) {
		for (long column : new LongOpenHashSet(construct.columns())) {
			level.getChunk(ChunkPos.getX(column), ChunkPos.getZ(column));
		}
		for (long column : new LongOpenHashSet(construct.columns())) {
			level.waitForEntities(new ChunkPos(column), 0);
		}
	}

	/** Сколько конструкций на всём сервере, вместе с теми, что лежат на диске. */
	static int count(MinecraftServer server) {
		int all = 0;
		for (ServerLevel level : server.getAllLevels()) {
			ServerConstructs constructs = of(level);
			all += constructs.all().size() + constructs.ledger().resting.size();
		}
		return all;
	}

	/** Свободное место двора; -1 — все заняты. Номера не повторяются ни в одном измерении: по месту видно, чьё оно, даже если измерение не названо. */
	int freePlot() {
		IntOpenHashSet taken = new IntOpenHashSet();
		for (ServerLevel other : level.getServer().getAllLevels()) {
			ServerConstructs constructs = of(other);
			constructs.all().forEach(construct -> taken.add(construct.plot));
			constructs.ledger().resting.values().forEach(entry -> taken.add(entry.plot()));
			taken.addAll(constructs.ledger().ruins.keySet());
		}
		Ledger ledger = ledger();
		for (int i = 0; i < Yard.PLOTS; i++) {
			int plot = (ledger.next + i) % Yard.PLOTS;
			if (!taken.contains(plot) && !littered(plot)) {
				ledger.next = (plot + 1) % Yard.PLOTS;
				ledger.setDirty();
				return plot;
			}
		}
		return -1;
	}

	/** Осталось ли на диске что-нибудь от прежней конструкции: сервер мог упасть раньше, чем записал, что она была. */
	boolean littered(int plot) {
		BlockPos zero = Yard.zero(plot, 0, 0);
		String file = "r." + (zero.getX() >> 9) + "." + (zero.getZ() >> 9) + ".mca";
		Path folder = DimensionType.getStorageFolder(level.dimension(), level.getServer().getWorldPath(LevelResource.ROOT));
		return Stream.of("region", "entities", "poi").anyMatch(kind -> Files.exists(folder.resolve(kind).resolve(file)));
	}

	/** Точно ли на диске ещё нет этого чанка двора. Можно спрашивать из любого потока. */
	public static boolean untouched(ServerLevel level, ChunkPos chunk) {
		return Yard.containsChunk(chunk.x) && of(level).untouched.contains(Yard.plotOfChunk(chunk.x, chunk.z));
	}

	/** Склеенные области измерения. */
	public Glue glue() {
		return ledger().glue;
	}

	/** Склеивает эту область. {@code false} — она уже склеена или областей в измерении слишком много. */
	public boolean glue(Patch patch) {
		ledger().setDirty();
		return glue().add(patch);
	}

	/** Убирает клей с этой области. {@code false} — его там нет. */
	public boolean unglue(Patch patch) {
		ledger().setDirty();
		return glue().remove(patch);
	}

	/** Убирает конструкцию насовсем. Блоков на её месте остаться не должно. */
	public void discard(ServerConstruct construct) {
		glue().forget(construct.plot);
		links().vanished(construct.plot);
		ledger().ruins.put(construct.plot, new Ledger.Ruin(construct.plot, List.copyOf(construct.columns())));
		drop(construct);
		save();
	}

	/** Стирает с диска места исчезнувших конструкций, когда их чанки выгрузятся. */
	private void sweep() {
		for (Ledger.Ruin ruin : List.copyOf(ledger().ruins.values())) {
			if (swept.contains(ruin.plot()) || !Broom.idle(level, ruin.columns())) {
				continue;
			}
			swept.add(ruin.plot());
			Broom.sweep(level, ruin.columns()).whenCompleteAsync((done, failed) -> {
				if (failed == null) {
					swept.remove(ruin.plot());
					ledger().ruins.remove(ruin.plot());
					ledger().setDirty();
				} else {
					LOG.warn("{}: место {} во дворе не подмести, попробую после перезапуска", level.dimension().identifier(), ruin.plot(), failed);
				}
			}, level.getServer());
		}
	}

	private void drop(ServerConstruct construct) {
		List<ServerConstruct> company = links().company(construct);
		links().leaves(construct.plot);
		letGo(construct);
		grips.release(construct);
		unlead(construct);
		watching.vanish(construct);
		if (construct.embodied()) {
			physicsNow().orders().remove(construct.id);
		}
		construct.release();
		untouched.remove(construct.plot);
		cover(construct, new LongOpenHashSet());
		remove(construct);
		handles.release(construct.id);
		arriving.remove(construct);
		newborn.remove(construct);
		company.stream().filter(one -> one != construct).forEach(this::gather);
	}

	/** Блоки мира из этой коробки только что стали конструкцией. */
	void lifted(ServerConstruct construct, Patch box) {
		watching.lift(construct, box);
	}

	/**
	 * Отделяет от конструкции эти её блоки: дальше они — своя.
	 *
	 * @param who кто попросил; {@code null} — никто
	 * @throws AssemblyException отделять нечего или нельзя, от неё ничего не останется, или больше нет места
	 */
	public ServerConstruct split(ServerConstruct whole, LongOpenHashSet blocks, @Nullable ServerPlayer who) throws AssemblyException {
		if (!whole.ready()) {
			throw Assembly.refusal("nothing");
		}
		Assembly.fits(level);
		letGo(whole);
		return parting.split(whole, blocks, who);
	}

	/** Рассыпает её на вещи, как взрыв. Самой её не станет в конце тика. */
	void crumble(ServerConstruct construct) {
		ConstructEvents.FOLD.invoker().fold(construct);
		tell(construct);
		shed(construct);
		impacts.crumble(construct.cells());
		// осколки видно только там, где она: к следующему тику её уже нет
		impacts.settle();
		// вода из неё не вещь
		wipe(construct);
	}

	/** Убирает её вместе с блоками. Сами они не выпадают, а всё, что лежало в них и висело на них, — выпадает. */
	void erase(ServerConstruct construct) {
		ConstructEvents.FOLD.invoker().fold(construct);
		tell(construct);
		shed(construct);
		for (long cell : all(construct)) {
			empty(BlockPos.of(cell));
		}
		wipe(construct);
		trail().ashore(construct.plot, Placement.about(construct.zero, construct.frame()));
		discard(construct);
		vanished(construct, Reason.REMOVED);
	}

	/** Рамки и картины падают: держаться им больше не за что. Сами они заметили бы это через пять секунд, а конструкции тогда уже не будет. */
	private void shed(ServerConstruct construct) {
		for (Entity entity : Attached.within(level, construct.box().inflate(1).move(construct.zero))) {
			if (Walking.stays(entity)) {
				if (entity instanceof BlockAttachedEntity hanging) {
					hanging.dropItem(level, null);
				}
				entity.discard();
			}
		}
	}

	/** Убирает блок, а из него вытряхивает всё, что внутри. */
	private void empty(BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		BlockEntity entity = state.hasBlockEntity() ? level.getBlockEntity(pos) : null;
		if (entity instanceof BeehiveBlockEntity hive) {
			hive.emptyAllLivingFromHive(null, state, BeehiveBlockEntity.BeeReleaseStatus.EMERGENCY);
		}
		level.setBlock(pos, Blocks.AIR.defaultBlockState(), Cargo.SILENT & ~Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS);
		if (entity instanceof Container box && !box.isEmpty()) {
			// ящик шалкера вещей из себя не высыпает: они выпадают вместе с ним
			Block.dropResources(state, level, pos, entity);
		}
	}

	/** Стирает всё, что в ней осталось. */
	private void wipe(ServerConstruct construct) {
		for (long cell : all(construct)) {
			level.setBlock(BlockPos.of(cell), Blocks.AIR.defaultBlockState(), Cargo.SILENT);
		}
	}

	/** Все её клетки, где не воздух, и растёкшаяся вода тоже. */
	private static LongArrayList all(ServerConstruct construct) {
		LongArrayList all = new LongArrayList();
		construct.each(state -> !state.isAir(), (pos, state) -> all.add(pos.asLong()));
		return all;
	}

	// посадка

	/**
	 * Сажает конструкцию: она подойдёт к ближайшему месту на сетке мира, и её блоки снова станут блоками мира.
	 *
	 * @param who кто попросил: место должно быть ему доступно, и ему скажут, если дойти не вышло; {@code null} — никто
	 * @throws AssemblyException сейчас её не посадить
	 */
	public void land(ServerConstruct construct, @Nullable ServerPlayer who) throws AssemblyException {
		land(construct, who, null, false);
	}

	/**
	 * То же, но напоследок по ней пройдёт {@link Wave волна}.
	 *
	 * @param heart клетка двора, в которой волна сойдётся; {@code null} — обойтись без неё
	 * @param glued склеена ли она клеем
	 */
	public void land(ServerConstruct construct, @Nullable ServerPlayer who, @Nullable BlockPos heart, boolean glued) throws AssemblyException {
		if (construct.landing == null) {
			construct.landing = Landing.begin(this, construct, who, heart, glued);
			grips.release(construct);
			pin(construct, false);
			hold(construct);
		}
	}

	/** Садится ли она сейчас. */
	public boolean landing(ServerConstruct construct) {
		return construct.landing != null;
	}

	/** Передумали сажать: дальше она сама по себе. */
	public void letGo(ServerConstruct construct) {
		if (construct.landing != null) {
			construct.landing.release();
			construct.landing = null;
			if (construct.wave != null && construct.wave.landing()) {
				calm(construct);
			}
			hold(construct);
		}
	}

	// волна

	/**
	 * Пускает по конструкции волну: её увидят все, кто видит конструкцию.
	 *
	 * @param stays стоять ли ей на месте, пока волна не пройдёт
	 */
	public void wave(ServerConstruct construct, Wave wave, boolean stays) {
		if (!Tuning.WAVE.get()) {
			return;
		}
		construct.wave = wave;
		construct.waved = level.getGameTime();
		construct.stays = stays;
		watching.wave(construct);
		hold(construct);
	}

	/** Больше её не ждёт: волна прошла, или конструкция понадобилась раньше. Игроки досмотрят волну и на ходу. */
	public void calm(ServerConstruct construct) {
		if (construct.wave != null) {
			construct.wave = null;
			construct.stays = false;
			hold(construct);
		}
	}

	/**
	 * Закрепляет конструкцию там, где она сейчас, хоть в воздухе, — или отпускает. Закреплённая висит и после перезапуска, пока её не
	 * возьмут, не посадят или не толкнут.
	 */
	public void pin(ServerConstruct construct, boolean pinned) {
		if (construct.pinned == pinned) {
			return;
		}
		construct.pinned = pinned;
		construct.regripped = true;
		if (pinned) {
			letGo(construct);
			grips.release(construct);
			unlead(construct);
			construct.motion(Vec3.ZERO, Vec3.ZERO);
			construct.moved = true;
			motion(construct, Vec3.ZERO, Vec3.ZERO);
		}
		hold(construct);
		save();
	}

	private void hold(ServerConstruct construct) {
		construct.order(physicsNow().orders(), orders -> orders.hold(construct.id, construct.held()));
	}

	/** Конструкция стоит точно над своим местом: её блоки уходят туда, а её самой больше нет. */
	void land(ServerConstruct construct, Placement goal) {
		construct.fit(Rooms.ask(engine(), construct));
		Waters.still(construct);
		Cargo cargo = new Cargo(level, construct.cells());
		Waters.clear(construct, cargo, goal);
		cargo.put(goal);
		trail().ashore(construct.plot, goal);
		Waters.land(construct, cargo);
		Frame frame = goal.frame();
		walking.land(construct, frame);
		landed.put(construct.id, new Landed(frame, level.getGameTime() + REMEMBERED));
		watching.land(construct, goal);
		discard(construct);
		cargo.announce();
		vanished(construct, Reason.LANDED);
	}

	/**
	 * Ставит конструкцию сюда сразу, не подводя: в мир или на другую конструкцию.
	 *
	 * @param goal куда едут её клетки — в мир или на чужое место двора
	 * @throws AssemblyException место занято, не загружено или это она сама
	 */
	public void place(ServerConstruct construct, Placement goal) throws AssemblyException {
		BlockPos at = new BlockPos(goal.to());
		// поза корабля — это где окажется его нуль
		goal = new Placement(construct.zero, goal.turn(), goal.of(construct.zero));
		ServerConstruct host = at(level, at);
		if (host == construct || Yard.contains(at) && (host == null || !host.ready())) {
			throw Assembly.refusal("nothing");
		}
		ConstructEvents.FOLD.invoker().fold(construct);
		tell(construct);
		if (host != null) {
			host.widen(construct.cells(), goal);
			load(host);
		}
		if (Landing.blocked(level, construct.cells().toLongArray(), goal, null, 0) >= 0) {
			throw Assembly.refusal("no_space");
		}
		letGo(construct);
		if (host == null) {
			land(construct, goal);
		} else {
			join(construct, host, goal);
		}
	}

	/** Блоки одной переходят на другую, а с ними и те, кто на ней стоит, и её доля общего хода. */
	private void join(ServerConstruct construct, ServerConstruct host, Placement goal) {
		letGo(host);
		construct.fit(Rooms.ask(engine(), construct));
		construct.weigh();
		host.weigh();
		double share = construct.weight() / Math.max(construct.weight() + host.weight(), 1e-6);
		Vec3 pace = host.velocity().lerp(construct.velocity(), share), spin = host.spin();
		Cargo cargo = new Cargo(level, construct.cells());
		cargo.put(goal);
		trail().ashore(construct.plot, goal);
		walking.move(construct, host.frame().within(goal.moved(host.zero.multiply(-1)).frame()), host);
		discard(construct);
		cargo.announce();
		tell(host);
		if (!host.pinned) {
			host.motion(pace, spin);
			motion(host, pace, spin);
		}
		vanished(construct, Reason.JOINED);
	}

	/** Где стоит конструкция, которая недавно стала блоками мира; {@code null} — такой не было. Клиент мог об этом ещё не узнать. */
	public @Nullable Frame landed(long id) {
		Landed one = landed.get(id);
		return one == null ? null : one.frame;
	}

	/** Нет ли в этом чанке двора ничего и никого: он не загружен, и конструкции рядом он не нужен. */
	public static boolean vacant(ServerLevel level, int chunkX, int chunkZ) {
		if (level.getChunkSource().hasChunk(chunkX, chunkZ)) {
			return false;
		}
		ServerConstruct construct = of(level).onPlot(Yard.plotOfChunk(chunkX, chunkZ));
		return construct == null || !construct.columns().contains(ChunkPos.asLong(chunkX, chunkZ));
	}

	// тик

	/**
	 * Самое начало тика, раньше пакетов игроков: итоги шага, который считался, пока игра была занята. Конструкции встают на новые
	 * места, а с ними и все, кто на них. Потом до конца тика ничего уже не сдвинется.
	 *
	 * @param now когда тик начался, нс по часам {@link System#nanoTime}
	 */
	public void settle(long now) {
		began = now;
		settle();
	}

	long began() {
		return began;
	}

	private void settle() {
		if (settled) {
			return;
		}
		settled = true;
		all().forEach(ServerConstruct::pause);
		if (physics != null && physics.settle()) {
			walking.carry();
			flesh.wounds().tick();
			watching.tell();
		} else {
			watching.still();
		}
	}

	/** Дальше тикают блоки и существа. */
	public void begin() {
		handles.tick();
		if (physics != null && physics.world().outdated()) {
			links().remember();
			physics.world().follow();
			all().forEach(construct -> construct.rig.hush());
			// новому движку могли рассказать не всё, а на палубах уже стоят
			all().stream().filter(construct -> !construct.embodied() && !arriving.contains(construct)).toList().forEach(this::tell);
		}
		if (stopped == Tuning.MOVE.get()) {
			stopped = !stopped;
			all().forEach(this::hold);
		}
		if (physics != null) {
			impacts.act();
			parting.act(impacts);
			impacts.settle();
			links().farewell();
		}
		if (physics != null && runs()) {
			for (ServerConstruct construct : List.copyOf(all())) {
				if (construct.wave != null && level.getGameTime() - construct.waved >= construct.wave.ticks()) {
					calm(construct);
				}
				if (construct.landing != null && construct.landing.tick()) {
					letGo(construct);
				}
			}
			grips.tick();
			for (ServerConstruct construct : List.copyOf(all())) {
				if (construct.lead != null && !construct.lead.holds()) {
					unlead(construct);
				}
			}
			landed.values().removeIf(one -> one.until < level.getGameTime());
			List.copyOf(all()).forEach(construct -> construct.tide.tick());
			for (ServerConstruct construct : List.copyOf(all())) {
				if (construct.ready() && construct.live()) {
					ConstructEvents.TICK.invoker().tick(construct);
				}
			}
		}
		if (hurry || level.getGameTime() % LOOK == 0 || stranded()) {
			hurry = false;
			look();
			Beacons.tell(level, this);
			if (!level.noSave()) {
				sweep();
			}
		}
		for (ServerConstruct construct : List.copyOf(arriving)) {
			if (arriving.contains(construct) && construct.arrived()) {
				arrive(construct);
			}
		}
	}

	void moved(Moved now) {
		ServerConstruct construct = get(now.body);
		if (construct != null) {
			if (construct.moved(now)) {
				refitting.add(construct);
			}
			track(construct);
		}
	}

	void filled(Filled now) {
		ServerConstruct construct = get(now.body);
		if (construct != null && !refitting.contains(construct)) {
			construct.rooms().fill(construct.frame(), now.room, now.kind, now.water, now.surface);
		}
	}

	void worked(Worked now) {
		ServerConstruct construct = get(now.body);
		if (construct != null) {
			construct.rig.worked(now);
		}
	}

	/** Отчёт прочитан, и движок можно спросить, какими стали отсеки. */
	void refit(EngineWorld engine) {
		refitting.forEach(construct -> construct.fit(Rooms.ask(engine, construct)));
		refitting.clear();
	}

	/** Все в мире сходили: движку уходит то, что изменилось, а игрокам — кто появился и кто с кем едет. */
	public void end() {
		if (!isEmpty()) {
			List<ServerConstruct> gone = new ArrayList<>();
			for (ServerConstruct construct : List.copyOf(all())) {
				tell(construct);
				if (construct.gone()) {
					gone.add(construct);
				} else if (!runs()) {
					construct.weigh();
				}
			}
			for (ServerConstruct construct : gone) {
				if (construct.exists()) {
					shed(construct);
					// от неё ничего не осталось, но где она была, ещё помнят
					trail().ashore(construct.plot, Placement.about(construct.zero, construct.frame()));
					discard(construct);
					vanished(construct, Reason.BROKEN);
				}
			}
			ledger().setDirty();
		}
		if (physics != null) {
			for (ServerConstruct construct : List.copyOf(all())) {
				if (construct.ready()) {
					construct.rig.tell(physics.orders(), Physics.gravity(level));
					rigged(construct, true);
					construct.winds.tell(physics.orders(), construct);
				}
			}
			physics.terrain().run();
		}
		rigging.tick();
		links().end();
		if (physics != null && runs()) {
			walking.weigh(physics.orders(), flesh);
			flesh.lead(physics.orders());
		}
		if (LITHIUM && level.getGameTime() % Sleepers.EVERY == 0) {
			all().forEach(construct -> Sleepers.rouse(level, construct.bounds().inflate(1)));
		}
		if (record && level.getGameTime() % LOOK == 0 && !level.noSave()) {
			// сами блоки игра пишет через секунды после перемены, а такие записи — раз в пять минут: упади сервер, и корабль бы пропал
			record = false;
			level.getDataStorage().scheduleSave();
		}
		light();
		// отсеки новорождённой игрок узнаёт вместе с ней: приди они тиком позже, в трюме мелькнуло бы море
		newborn.stream().filter(construct -> construct.tide.near()).forEach(construct -> construct.fit(Rooms.ask(physics.world(), construct)));
		watching.tick();
		// раньше кораблей о верёвках не говорят: игроку было бы не к чему их привязать
		rigging.tell();
		newborn.clear();
		for (Entity entity : walking.changed()) {
			PlayerLookup.tracking(entity).forEach(player -> tellRide(entity, player, false));
		}
	}

	/** Самый конец тика: движок начинает следующий шаг и считает его, пока сервер ждёт. */
	public void start() {
		settled = false;
		if (physics != null && runs()) {
			for (ServerConstruct construct : all()) {
				if (construct.ready()) {
					// тяготение могли сменить и после конца тика, а мир и шары, которые держат столько-то килограммов, обязаны узнать о нём разом
					construct.rig.weigh(physics.orders(), Physics.gravity(level));
				}
			}
			newborn.forEach(construct -> rigged(construct, !construct.rig.waits()));
			physics.start();
		}
	}

	private void rigged(ServerConstruct construct, boolean now) {
		if (construct.unrigged == now) {
			construct.unrigged = !now;
			hold(construct);
		}
	}

	/** Не остановлено ли время командой {@code /tick freeze}. Силам, которые даются на тик, без шага копиться нельзя. */
	private boolean runs() {
		return level.tickRateManager().runsNormally();
	}

	// существа

	@Override
	public Walking walking() {
		return walking;
	}

	@Override
	public @Nullable EngineWorld engine() {
		if (physics == null) {
			return null;
		}
		settle();
		renew();
		return physics.world();
	}

	@Override
	public @Nullable Orders orders() {
		return physics == null ? null : physics.orders();
	}

	/** Игрок уходит из этого измерения — в другое или, погибнув, в новую жизнь, хотя бы и здесь же. */
	public void left(ServerPlayer player) {
		watching.left(player);
		rigging.left(player);
	}

	/** Игрок переставлен сервером. Место ему скажет следующий пакет, а от чего оно отсчитано — этот. */
	public void placed(ServerPlayer player) {
		rouse(player.getBoundingBox().inflate(1));
		walking.placed(player);
		tellRide(player, player, false, Optional.ofNullable(Ride.host(player)).map(host -> host.frame().pose()));
		hurry = true;
	}

	/**
	 * Говорит игроку, с какой конструкцией едет существо.
	 *
	 * @param fresh он только что его увидел
	 */
	public void tellRide(Entity entity, ServerPlayer player, boolean fresh) {
		tellRide(entity, player, fresh, Optional.empty());
	}

	private void tellRide(Entity entity, ServerPlayer player, boolean fresh, Optional<Pose> placed) {
		Ride ride = Ride.of(entity);
		if (ride != null && (ride.host() != 0 || !fresh) && ServerPlayNetworking.canSend(player, RidePayload.TYPE)) {
			ServerPlayNetworking.send(player, new RidePayload(entity.getId(), ride.host(), fresh, entity.isPassenger(), placed));
		}
	}

	/**
	 * Ждёт, пока игра досчитает свет новорождённых: блоки приехали во двор в этот же тик, а чанк уходит игроку вместе со светом. Считает
	 * его отдельный поток, пока идёт тик, поэтому ждать обычно нечего. Не успел — свет придёт вдогонку. При крушении, когда сервер и так
	 * не успевает, темнота в обломке на долю секунды не видна, а лишняя задержка видна всем.
	 */
	private void light() {
		if (newborn.isEmpty()) {
			return;
		}
		ServerChunkCache chunks = level.getChunkSource();
		List<ServerConstruct> waiting = List.copyOf(newborn);
		CompletableFuture<Void> ready = CompletableFuture.allOf(waiting.stream().flatMap(construct -> construct.columns().longStream()
				.mapToObj(column -> chunks.getLightEngine().waitForPendingTasks(ChunkPos.getX(column), ChunkPos.getZ(column)))).toArray(CompletableFuture[]::new));
		boolean wreck = waiting.stream().allMatch(construct -> construct.from != 0);
		long deadline = wreck ? began + WRECK_WAIT : System.nanoTime() + LIGHT_WAIT;
		chunks.mainThreadProcessor.managedBlock(() -> ready.isDone() || System.nanoTime() > deadline);
		if (!ready.isDone()) {
			waiting.forEach(construct -> watching.dusk(construct, true));
			ready.thenRunAsync(() -> waiting.forEach(watching::light), level.getServer());
		}
	}

	// кто кому нужен

	/** Кого пора поднять с диска, кого — положить, а кто живёт или замирает вместе с миром вокруг. Соединённые — всегда все вместе. */
	private void look() {
		links().look();
		for (Ledger.Entry entry : List.copyOf(ledger().resting.values())) {
			Shadow shadow = entry.shadow();
			if (lives(shadow) || seen(shadow, EARLY)) {
				wake(entry);
			}
		}
		Int2IntMap companies = links().companies();
		// чьи компании живут, какие нужны и каким на диск ещё рано
		IntSet live = new IntOpenHashSet(), needed = new IntOpenHashSet(), early = new IntOpenHashSet();
		for (ServerConstruct construct : List.copyOf(all())) {
			int company = companies.getOrDefault(construct.plot, construct.plot);
			if (!construct.ready()) {
				early.add(company);
			} else if (construct.bounds().maxY < level.getMinY() - VOID) {
				lose(construct);
			} else {
				Shadow shadow = new Shadow(construct.frame(), construct.box());
				boolean lives = lives(shadow);
				if (lives) {
					live.add(company);
				}
				if (lives || seen(shadow, LATE) || construct.called > level.getGameTime()) {
					needed.add(company);
				}
			}
		}
		for (ServerConstruct construct : List.copyOf(all())) {
			int company = companies.getOrDefault(construct.plot, construct.plot);
			if (!construct.ready()) {
				continue;
			}
			boolean lives = live.contains(company);
			if (construct.live() != lives) {
				construct.live(lives);
				hold(construct);
			}
			if (needed.contains(company)) {
				construct.lonely = 0;
				Crew.disembark(level, construct);
			} else if (++construct.lonely <= PATIENCE) {
				early.add(company);
			}
		}
		for (ServerConstruct construct : List.copyOf(all())) {
			if (construct.lonely > PATIENCE && !early.contains(companies.getOrDefault(construct.plot, construct.plot))) {
				rest(construct);
			}
		}
	}

	/** Пропадает в пустоте под миром со всем, что в ней было и на ней висело. Кто на ней ехал, дальше летит сам. */
	private void lose(ServerConstruct construct) {
		Attached.within(level, construct.box().inflate(1).move(construct.zero)).stream().filter(Walking::stays).forEach(Entity::discard);
		// снять блоки и никуда не поставить
		new Cargo(level, construct.cells());
		trail().ashore(construct.plot, Placement.about(construct.zero, construct.frame()));
		discard(construct);
		vanished(construct, Reason.LOST);
	}

	/** Стоит ли кто-то из игроков на замершем корабле: он только что вошёл, и мир вокруг вот-вот оживёт. */
	private boolean stranded() {
		for (ServerPlayer player : level.players()) {
			if (Ride.host(player) instanceof ServerConstruct ship && ship.frozen()) {
				return true;
			}
		}
		return false;
	}

	/** Тикает ли мир хоть под одним её краем: живёт она только целиком. */
	private boolean lives(Shadow shadow) {
		DistanceManager distances = level.getChunkSource().chunkMap.getDistanceManager();
		boolean[] lives = {false};
		shadow.chunks(chunk -> lives[0] |= distances.inEntityTickingRange(chunk));
		return lives[0];
	}

	private boolean seen(Shadow shadow, double margin) {
		for (ServerPlayer player : level.players()) {
			if (watching.sees(player, shadow, margin)) {
				return true;
			}
		}
		return false;
	}

	/** Чанки мира под конструкцией должны быть загружены. */
	private void cover(ServerConstruct construct, Frame frame, AABB box) {
		if (construct.hullFrame != null && box.equals(construct.hullBox) && construct.hullFrame.apart(frame, box) < STEP) {
			return;
		}
		construct.hullFrame = frame;
		construct.hullBox = box;
		LongOpenHashSet now = new LongOpenHashSet();
		new Shadow(frame, box.inflate(MARGIN + STEP + construct.rush())).chunks(now::add);
		links().along(construct.plot, now::add);
		cover(construct, now);
	}

	/** Её верёвки протянулись над другими чанками. */
	void cover(ServerConstruct construct) {
		construct.hullFrame = null;
		track(construct);
	}

	/** Берёт билеты на эти чанки мира и отпускает прежние. */
	private void cover(ServerConstruct construct, LongOpenHashSet now) {
		ServerChunkCache chunks = level.getChunkSource();
		for (long chunk : now) {
			if (!construct.hull.contains(chunk) && hulls.addTo(chunk, 1) == 0) {
				chunks.addTicketWithRadius(Tickets.HULL, new ChunkPos(chunk), Tickets.RADIUS);
			}
		}
		for (long chunk : construct.hull) {
			if (!now.contains(chunk) && hulls.addTo(chunk, -1) == 1) {
				hulls.remove(chunk);
				chunks.removeTicketWithRadius(Tickets.HULL, new ChunkPos(chunk), Tickets.RADIUS);
			}
		}
		construct.hull = now;
	}

	@Override
	protected void track(ServerConstruct construct) {
		super.track(construct);
		if (construct.box().getXsize() > 0) {
			cover(construct, construct.frame(), construct.box());
		}
	}

	// с диска и на диск

	/** Поднимает её, а с ней и всех, с кем она соединена. */
	private ServerConstruct wake(Ledger.Entry entry) {
		IntList plots = links().company(entry.plot());
		List<Ledger.Entry> company = ledger().resting.values().stream().filter(one -> plots.contains(one.plot())).toList();
		boolean lives = company.stream().anyMatch(one -> lives(one.shadow()));
		company.forEach(one -> raise(one, lives));
		return find(entry.uuid());
	}

	private void raise(Ledger.Entry entry, boolean lives) {
		ledger().resting.remove(entry.uuid());
		ServerConstruct construct = new ServerConstruct(level, entry.uuid(), handles.next(), entry.plot(), Frame.of(entry.pose()));
		construct.recall(entry);
		construct.live(lives);
		entry.columns().forEach(construct::take);
		add(construct);
		cover(construct, construct.frame(), entry.box());
		arriving.add(construct);
	}

	private void arrive(ServerConstruct construct) {
		arriving.remove(construct);
		construct.changedAll();
		tell(construct);
		gather(construct);
		Sky.spill(construct);
		appeared(construct, Origin.LOADED);
	}

	/** Соединённые трогаются с места вместе: пока хоть одна ещё загружается, остальные её ждут. */
	private void gather(ServerConstruct construct) {
		List<ServerConstruct> company = links().company(construct);
		boolean waits = !company.stream().allMatch(ServerConstruct::embodied);
		for (ServerConstruct one : company) {
			if (one.awaits != waits) {
				one.awaits = waits;
				hold(one);
			}
		}
	}

	/** Родилась ли она в этом тике из блоков, которые только что стояли в другом месте: игрок должен увидеть её в тот же миг. */
	boolean sudden(ServerConstruct construct) {
		return untouched.contains(construct.plot) && newborn.contains(construct);
	}

	/** О новой конструкции — сразу, не дожидаясь конца тика: в этот же тик на неё могут встать. */
	@Override
	protected void tell(ServerConstruct construct) {
		super.tell(construct);
		if (arriving.contains(construct)) {
			return;
		}
		Physics physics = physicsNow();
		boolean born = !construct.embodied();
		construct.tell(physics.orders(), physics.book());
		if (construct.adrift && construct.embodied()) {
			construct.adrift = false;
			physics.orders().doubt(construct.id);
		}
		track(construct);
		if (born && construct.embodied()) {
			links().born(construct.plot);
		}
		if (born && construct.embodied() && !construct.gone()) {
			newborn.add(construct);
			Crew.disembark(level, construct);
		}
	}

	/** Догружает с диска ту, что нужна прямо сейчас. */
	private void bring(ServerConstruct construct) {
		load(construct);
		if (arriving.contains(construct)) {
			arrive(construct);
		}
	}

	/** Поднимает с диска всех, кто лежит в этой коробке мира: туда сейчас поставят игрока. */
	private void rouse(AABB space) {
		for (Ledger.Entry entry : List.copyOf(ledger().resting.values())) {
			if (entry.touches(space)) {
				wake(entry);
			}
		}
		for (ServerConstruct construct : List.copyOf(arriving)) {
			if (construct.saved != null && construct.saved.touches(space)) {
				bring(construct);
			}
		}
	}

	/** Кладёт конструкцию на диск вместе со всеми, кто на ней. */
	public void rest(ServerConstruct construct) {
		ledger().resting.put(construct.uuid, construct.entry());
		save();
		Attached.untie(level, construct);
		Crew.embark(level, construct);
		drop(construct);
		vanished(construct, Reason.STORED);
	}

	/** Сервер останавливается. Дальше чанки уйдут на диск в каком попало порядке, поэтому команда занимает свои места заранее. */
	public void stop() {
		impacts.spill();
		for (ServerConstruct construct : all()) {
			if (construct.embodied()) {
				Crew.embark(level, construct);
			}
		}
	}

	// корабль, которого ждёт игрок

	/** Лежит ли она на диске или ещё только поднимается с него. */
	public boolean stored(UUID uuid) {
		ServerConstruct construct = find(uuid);
		return construct == null ? ledger().resting.containsKey(uuid) : !construct.ready();
	}

	/** Где этот корабль; {@code null} — такого больше нет. */
	public @Nullable Frame whereabouts(UUID uuid) {
		Ledger.Entry entry = ledger().resting.get(uuid);
		ServerConstruct construct = find(uuid);
		return entry != null ? Frame.of(entry.pose()) : construct != null ? construct.frame() : null;
	}

	/** Зовёт корабль, на котором появится игрок, хотя рядом пока никого. {@code null} — ещё грузится или его больше нет. */
	public @Nullable ServerConstruct summon(UUID uuid, boolean now) {
		Ledger.Entry entry = ledger().resting.get(uuid);
		ServerConstruct construct = entry != null ? wake(entry) : find(uuid);
		if (construct == null) {
			return null;
		}
		construct.called = level.getGameTime() + CALLED;
		// пустой сервер миров не тикает, поэтому дождаться корабля надо здесь
		if (!construct.embodied() && (now || construct.loaded())) {
			bring(construct);
		}
		return construct.ready() ? construct : null;
	}

	/** Поднимает с диска корабль, чья это клетка двора, и ждёт его; {@code null} — корабля там больше нет. */
	public @Nullable ServerConstruct fetch(BlockPos yard) {
		if (!Yard.contains(yard)) {
			return null;
		}
		Ledger.Entry entry = resting(yard);
		ServerConstruct construct = entry != null ? wake(entry) : at(yard.getX(), yard.getZ());
		if (construct != null) {
			construct.called = level.getGameTime() + CALLED;
			if (!construct.embodied()) {
				bring(construct);
			}
		}
		return construct == null || !construct.exists() ? null : construct;
	}

	private Ledger.@Nullable Entry resting(BlockPos yard) {
		int plot = Yard.plot(yard.getX(), yard.getZ());
		return ledger().resting.values().stream().filter(entry -> entry.plot() == plot).findFirst().orElse(null);
	}

	/** Игрок возрождается у кровати на корабле: место — в мире. */
	public @Nullable TeleportTransition home(ServerPlayer player, TeleportTransition yard) {
		Vec3 at = yard.position();
		ServerConstruct construct = fetch(BlockPos.containing(at));
		if (construct == null) {
			return null;
		}
		Vec3 look = construct.frame().turnOut(Vec3.directionFromRotation(yard.xRot(), yard.yRot()));
		// сам он ещё лежит мёртвый, а встанет во весь рост
		Vec3 feet = Figure.feet(construct, player.getDimensions(net.minecraft.world.entity.Pose.STANDING).makeBoundingBox(Vec3.ZERO), at);
		return yard.withPosition(feet).withRotation(Stance.yaw(look, yard.yRot()), Stance.pitch(look));
	}

	/** Где сейчас в мире эта клетка двора, даже если корабль не загружен или уже стал блоками мира; {@code null} — о нём больше не помнят. */
	@Nullable BlockPos where(BlockPos yard) {
		int plot = Yard.plot(yard.getX(), yard.getZ());
		Placement ashore = trail().ashore(plot);
		if (ashore != null) {
			return ashore.of(yard);
		}
		ServerConstruct construct = onPlot(plot);
		Ledger.Entry entry = construct == null ? resting(yard) : null;
		Frame frame = construct != null ? construct.frame() : entry != null ? Frame.of(entry.pose()) : null;
		if (frame == null) {
			return null;
		}
		Vec3 at = Vec3.atCenterOf(yard.subtract(Yard.zero(plot, level.getMinY(), level.getHeight())));
		return BlockPos.containing(frame.out(at.x, at.y, at.z));
	}

	// что случилось в мире

	@Override
	public void changed(BlockPos pos, BlockState now) {
		impacts.changed(pos);
		if (ledger != null && !moving) {
			links.changed(pos);
		}
		super.changed(pos, now);
		if (physics != null && !Yard.contains(pos)) {
			physics.terrain().changed(SectionPos.asLong(pos));
		} else if (physics != null && !moving && !now.isAir() && alone(pos)) {
			// механизм поставил блок в пустоту рядом с кораблём: держаться ему не за что, и пусть летит сам. А в трюме он повиснет, как в любом пруду
			ServerConstruct ship = at(pos.getX(), pos.getZ());
			if (ship != null && ship.room(pos) == Rooms.OUT) {
				ship.adrift = true;
			}
		}
	}

	/** Лента на земле могла побежать иначе. */
	public void road(BlockPos pos) {
		if (physics != null) {
			physics.terrain().roads().doubt(pos);
		}
	}

	/** Ни одного соседа, хотя бы и ребром: за них блоки корабля и держатся. */
	private boolean alone(BlockPos pos) {
		for (BlockPos near : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1))) {
			int away = near.distManhattan(pos);
			if ((away == 1 || away == 2) && !level.getBlockState(near).isAir()) {
				return false;
			}
		}
		return true;
	}

	/** Сменились датапаки: у блоков другие свойства. */
	public void refresh() {
		if (physics != null) {
			physics.book().retell();
			physics.orders().refresh();
		}
	}

	public void unloaded(ChunkPos chunk) {
		if (physics != null && !Yard.containsChunk(chunk.x)) {
			links().unloaded(chunk);
			physics.unloaded(chunk);
		}
	}

	/** Чанк двора отправлен игроку: теперь можно показать и тех, кто в нём живёт. */
	public void given(ServerPlayer player, ChunkPos chunk) {
		AABB column = new AABB(chunk.getMinBlockX(), level.getMinY(), chunk.getMinBlockZ(), chunk.getMinBlockX() + 16, level.getMaxY() + 1, chunk.getMinBlockZ() + 16);
		((LevelAccessor) level).dragonfly$entities().get(column, entity -> {
			ChunkMap.TrackedEntity tracked = level.getChunkSource().chunkMap.entityMap.get(entity.getId());
			if (tracked != null) {
				tracked.updatePlayer(player);
			}
		});
	}

	/** Есть ли в мире конструкция с этим местом, хотя бы на покое. */
	public boolean knows(int plot) {
		return onPlot(plot) != null || ledger().resting.values().stream().anyMatch(entry -> entry.plot() == plot);
	}

	/** Видит ли игрок то место, где эта клетка: клетки мира видны всегда, а клетки двора — вместе с их конструкцией. */
	public boolean shows(ServerPlayer player, BlockPos pos) {
		ServerConstruct construct = Yard.contains(pos) ? at(pos.getX(), pos.getZ()) : null;
		return construct != null ? construct.watchers.containsKey(player) : !Yard.contains(pos);
	}

	/** Виден ли чанк двора игроку. */
	public boolean sees(ServerPlayer player, int chunkX, int chunkZ) {
		ServerConstruct construct = onPlot(Yard.plotOfChunk(chunkX, chunkZ));
		LongOpenHashSet given = construct == null ? null : construct.watchers.get(player);
		return given != null && given.contains(ChunkPos.asLong(chunkX, chunkZ));
	}

	/** Толкает конструкцию: импульс в кг·блок/с в точке мира. */
	public void strike(ServerConstruct construct, Vec3 impulse, Vec3 point) {
		construct.order(physicsNow().orders(), orders -> orders.strike(construct.id, (float) impulse.x, (float) impulse.y, (float) impulse.z,
				Pose.fixed(point.x), Pose.fixed(point.y), Pose.fixed(point.z)));
	}

	/**
	 * Подливает жидкость в отсек, где лежит эта клетка двора; меньше нуля — вычерпывает.
	 *
	 * @param blocks сколько, блоков
	 * @return на сколько её там стало больше: в полный отсек не нальёшь, из пустого не вычерпаешь, а разные жидкости не смешать
	 */
	public float pour(BlockPos yard, Fluid fluid, float blocks) {
		ServerConstruct construct = Yard.contains(yard) ? at(yard.getX(), yard.getZ()) : null;
		int kind = Fluids.kind(fluid);
		if (construct == null || !construct.embodied() || kind == 0) {
			return 0;
		}
		if (!construct.rooms().wet()) {
			// пока воды нигде нет, движок об отсеках не рассказывает
			construct.fit(Rooms.ask(engine(), construct));
		}
		int place = construct.room(yard);
		Rooms.Room room = construct.rooms().room(place);
		Rooms.Fill fill = construct.rooms().fill(place);
		if (room == null || fill != null && fill.fluid() != Fluids.source(fluid)) {
			return 0;
		}
		float was = fill == null ? 0 : fill.water(), change = Math.clamp(was + blocks, 0, room.volume()) - was;
		if (change != 0) {
			construct.rooms().pour(place, was + change);
			BlockPos cell = yard.subtract(construct.zero);
			physicsNow().orders().pour(construct.id, cell.getX(), cell.getY(), cell.getZ(), kind, change);
		}
		return change;
	}

	/** Задаёт скорости: блоков и радиан в секунду. Закреплённая от этого срывается с места. */
	public void launch(ServerConstruct construct, Vec3 velocity, Vec3 spin) {
		pin(construct, false);
		motion(construct, velocity, spin);
	}

	void motion(ServerConstruct construct, Vec3 velocity, Vec3 spin) {
		construct.order(physicsNow().orders(), orders -> orders.motion(construct.id, (float) velocity.x, (float) velocity.y, (float) velocity.z, (float) spin.x, (float) spin.y, (float) spin.z));
	}

	@Override
	public void close() {
		inhabit(false);
		if (physics != null) {
			physics.close();
			physics = null;
		}
	}
}
