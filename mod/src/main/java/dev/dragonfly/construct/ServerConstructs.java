package dev.dragonfly.construct;

import dev.dragonfly.engine.EngineWorld;
import dev.dragonfly.engine.protocol.Moved;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.engine.protocol.Pose;
import dev.dragonfly.entity.Attached;
import dev.dragonfly.entity.Crew;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.entity.Stance;
import dev.dragonfly.entity.Walking;
import dev.dragonfly.mixin.LevelAccessor;
import dev.dragonfly.net.RidePayload;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Конструкции измерения на сервере: рождение, загрузка вместе с местностью, физика, рассылка игрокам. */
public final class ServerConstructs extends Constructs<ServerConstruct> implements AutoCloseable {
	/** Раз во сколько тиков смотреть, кто кому нужен. */
	private static final int LOOK = 20;
	/** Конструкция поднимается с диска чуть раньше, чем покажется на глаза, а ложится на диск чуть позже, чем скроется: блоков. */
	private static final double EARLY = 32, LATE = 64;
	/** Столько осмотров подряд она должна быть никому не нужна. */
	private static final int PATIENCE = 5;
	/** Столько тиков она ждёт того, кто её позвал. */
	private static final int CALLED = 100;
	/** Чанки мира загружаются с таким запасом вокруг неё, блоков: столько же рядом с ней летит тот, кто подпрыгнул. */
	private static final double MARGIN = 4;
	/** Сколько ждать света новой конструкции, нс. */
	private static final long LIGHT_WAIT = 100_000_000;

	private final ServerLevel level;
	private final Handles handles = new Handles();
	private final Watching watching;
	private final Walking walking;
	private final List<Arrival> arrivals = new ArrayList<>();
	/** Сколько конструкций держит каждый чанк мира. */
	private final Long2IntOpenHashMap hulls = new Long2IntOpenHashMap();
	/** Появляется с первой конструкцией: измерения без них движку не стоят ничего. */
	private @Nullable Physics physics;
	private @Nullable Ledger ledger;
	/** Забраны ли итоги последнего шага. */
	private boolean settled;
	/** Осмотреться в ближайший же тик. */
	private boolean hurry;

	/** Ждёт, пока загрузятся её чанки. */
	private record Arrival(ServerConstruct construct, Consumer<ServerConstruct> then) {
	}

	public ServerConstructs(ServerLevel level) {
		this.level = level;
		watching = new Watching(level, this);
		walking = new Walking(level, this);
	}

	public static ServerConstructs of(ServerLevel level) {
		return (ServerConstructs) ((Holder) level).dragonfly$constructs();
	}

	public static @Nullable ServerConstruct at(ServerLevel level, BlockPos pos) {
		return Yard.contains(pos) ? of(level).at(pos.getX(), pos.getZ()) : null;
	}

	/** Физика измерения, если в нём есть хоть одна конструкция. */
	public @Nullable Physics physics() {
		return physics;
	}

	private Physics physicsNow() {
		if (physics == null) {
			physics = new Physics(level, this);
		}
		return physics;
	}

	private Ledger ledger() {
		if (ledger == null) {
			ledger = level.getDataStorage().computeIfAbsent(Ledger.TYPE);
			ledger.living = () -> all().stream().map(ServerConstruct::entry).filter(Objects::nonNull).toList();
		}
		return ledger;
	}

	// рождение и смерть

	/**
	 * Заводит пустую конструкцию на свободном месте двора.
	 *
	 * @param columns чанки двора, которые ей понадобятся: номера от её нуля
	 * @param then    что сделать, когда они загрузятся, — обычно поставить блоки
	 */
	public ServerConstruct create(Frame frame, Iterable<ChunkPos> columns, Consumer<ServerConstruct> then) {
		ServerConstruct construct = new ServerConstruct(level, UUID.randomUUID(), handles.next(), freePlot(), frame);
		construct.live(true);
		for (ChunkPos column : columns) {
			construct.take(ChunkPos.asLong((construct.zero.getX() >> 4) + column.x, (construct.zero.getZ() >> 4) + column.z));
		}
		add(construct);
		arrivals.add(new Arrival(construct, then));
		return construct;
	}

	private int freePlot() {
		Ledger ledger = ledger();
		for (int i = 0; i < Yard.PLOTS; i++) {
			int plot = (ledger.next + i) % Yard.PLOTS;
			if (onPlot(plot) == null && ledger.resting.values().stream().noneMatch(entry -> entry.plot() == plot)) {
				ledger.next = (plot + 1) % Yard.PLOTS;
				ledger.setDirty();
				return plot;
			}
		}
		throw new IllegalStateException("Во дворе кончились места");
	}

	/** Убирает конструкцию насовсем. Блоков на её месте остаться не должно. */
	public void discard(ServerConstruct construct) {
		drop(construct);
		ledger().setDirty();
	}

	private void drop(ServerConstruct construct) {
		watching.vanish(construct);
		if (construct.embodied()) {
			physicsNow().orders().remove(construct.id);
		}
		construct.release();
		cover(construct, null);
		remove(construct);
		handles.release(construct.id);
		arrivals.removeIf(arrival -> arrival.construct == construct);
	}

	// тик

	/**
	 * Самое начало тика, раньше пакетов игроков: итоги шага, который считался, пока игра была занята. Конструкции встают на новые
	 * места, а с ними и все, кто на них. Потом до конца тика ничего уже не сдвинется.
	 */
	public void settle() {
		if (settled) {
			return;
		}
		settled = true;
		all().forEach(construct -> construct.advance(construct.frame()));
		if (physics != null && physics.settle()) {
			walking.carry();
			watching.tell();
		}
	}

	/** Дальше тикают блоки и существа. */
	public void begin() {
		if (physics != null && physics.world().follow()) {
			// новому движку могли рассказать не всё, а на палубах уже стоят
			all().stream().filter(construct -> !construct.embodied() && !arrives(construct)).toList().forEach(this::tell);
		}
		if (hurry || level.getGameTime() % LOOK == 0) {
			hurry = false;
			look();
		}
		for (Arrival arrival : List.copyOf(arrivals)) {
			if (arrival.construct.arrived()) {
				arrive(arrival);
			}
		}
	}

	void moved(Moved now) {
		ServerConstruct construct = get(now.body);
		if (construct != null) {
			construct.moved(now);
			track(construct);
		}
	}

	/** Все в мире сходили: движку уходит то, что изменилось, а игрокам — кто появился и кто с кем едет. */
	public void end() {
		if (!isEmpty()) {
			List<ServerConstruct> gone = new ArrayList<>();
			for (ServerConstruct construct : List.copyOf(all())) {
				if (!arrives(construct)) {
					tell(construct);
					if (construct.gone()) {
						gone.add(construct);
					}
				}
			}
			gone.forEach(this::discard);
			ledger().setDirty();
		}
		if (physics != null) {
			walking.weigh(physics.orders());
		}
		watching.tick();
		for (Entity entity : walking.changed()) {
			PlayerLookup.tracking(entity).forEach(player -> tellRide(entity, player, false));
		}
	}

	/** Самый конец тика: движок начинает следующий шаг и считает его, пока сервер ждёт. */
	public void start() {
		settled = false;
		if (physics != null && level.tickRateManager().runsNormally()) {
			physics.start();
		}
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
		return physics.world();
	}

	@Override
	public @Nullable Orders orders() {
		return physics == null ? null : physics.orders();
	}

	/** Игрок переставлен сервером. Место ему скажет следующий пакет, а от чего оно отсчитано — этот. */
	public void placed(ServerPlayer player) {
		rouse(player.getBoundingBox().inflate(1));
		walking.placed(player);
		tellRide(player, player, false);
		hurry = true;
	}

	/**
	 * Говорит игроку, с какой конструкцией едет существо.
	 *
	 * @param fresh он только что его увидел
	 */
	public void tellRide(Entity entity, ServerPlayer player, boolean fresh) {
		Ride ride = Ride.of(entity);
		if (ride != null && (ride.host() != 0 || !fresh) && ServerPlayNetworking.canSend(player, RidePayload.TYPE)) {
			ServerPlayNetworking.send(player, new RidePayload(entity.getId(), ride.host(), fresh));
		}
	}

	/**
	 * Ждёт, пока игра досчитает свет во дворе: блоки приехали туда в этот же тик, а чанк уходит игроку вместе со светом. Считает
	 * его отдельный поток, пока идёт тик, поэтому ждать обычно нечего. Не успел — свет придёт вдогонку.
	 */
	private void light(ServerConstruct construct) {
		ServerChunkCache chunks = level.getChunkSource();
		CompletableFuture<?>[] columns = construct.around().longStream()
				.mapToObj(column -> chunks.getLightEngine().waitForPendingTasks(ChunkPos.getX(column), ChunkPos.getZ(column))).toArray(CompletableFuture[]::new);
		CompletableFuture<Void> ready = CompletableFuture.allOf(columns);
		long deadline = System.nanoTime() + LIGHT_WAIT;
		chunks.mainThreadProcessor.managedBlock(() -> ready.isDone() || System.nanoTime() > deadline);
		if (!ready.isDone()) {
			ready.thenRunAsync(() -> watching.light(construct), level.getServer());
		}
	}

	// кто кому нужен

	/** Кого пора поднять с диска, кого — положить, а кто живёт или замирает вместе с миром вокруг. */
	private void look() {
		for (Ledger.Entry entry : List.copyOf(ledger().resting.values())) {
			if (lives(entry.bounds()) || seen(entry.bounds(), EARLY)) {
				wake(entry);
			}
		}
		for (ServerConstruct construct : List.copyOf(all())) {
			if (!construct.embodied()) {
				continue;
			}
			boolean lives = lives(construct.bounds());
			if (construct.live() != lives) {
				construct.live(lives);
				physicsNow().orders().hold(construct.id, !lives);
			}
			if (lives || seen(construct.bounds(), LATE) || construct.called > level.getGameTime()) {
				construct.lonely = 0;
				Crew.disembark(level, construct);
			} else if (++construct.lonely > PATIENCE) {
				rest(construct);
			}
		}
	}

	/** Тикает ли мир хоть под одним её краем: живёт она только целиком. */
	private boolean lives(AABB space) {
		DistanceManager distances = level.getChunkSource().chunkMap.getDistanceManager();
		int highX = Mth.floor(space.maxX) >> 4, highZ = Mth.floor(space.maxZ) >> 4;
		for (int x = Mth.floor(space.minX) >> 4; x <= highX; x++) {
			for (int z = Mth.floor(space.minZ) >> 4; z <= highZ; z++) {
				if (distances.inEntityTickingRange(ChunkPos.asLong(x, z))) {
					return true;
				}
			}
		}
		return false;
	}

	private boolean seen(AABB space, double margin) {
		for (ServerPlayer player : level.players()) {
			if (watching.sees(player, space, margin)) {
				return true;
			}
		}
		return false;
	}

	/** Берёт билеты на чанки мира под ней и отпускает те, откуда она ушла. {@code null} — отпустить все. */
	private void cover(ServerConstruct construct, @Nullable AABB space) {
		int lowX = 0, lowZ = 0, highX = Integer.MIN_VALUE, highZ = 0;
		if (space != null) {
			lowX = Mth.floor(space.minX - MARGIN) >> 4;
			lowZ = Mth.floor(space.minZ - MARGIN) >> 4;
			highX = Mth.floor(space.maxX + MARGIN) >> 4;
			highZ = Mth.floor(space.maxZ + MARGIN) >> 4;
		}
		if (lowX == construct.hullLowX && lowZ == construct.hullLowZ && highX == construct.hullHighX && highZ == construct.hullHighZ) {
			return;
		}
		construct.hullLowX = lowX;
		construct.hullLowZ = lowZ;
		construct.hullHighX = highX;
		construct.hullHighZ = highZ;
		LongOpenHashSet now = new LongOpenHashSet();
		for (int x = lowX; x <= highX; x++) {
			for (int z = lowZ; z <= highZ; z++) {
				now.add(ChunkPos.asLong(x, z));
			}
		}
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
		construct.hull.clear();
		construct.hull.addAll(now);
	}

	@Override
	protected void track(ServerConstruct construct) {
		super.track(construct);
		if (construct.box().getXsize() > 0) {
			cover(construct, construct.bounds());
		}
	}

	// с диска и на диск

	private ServerConstruct wake(Ledger.Entry entry) {
		ledger().resting.remove(entry.uuid());
		ServerConstruct construct = new ServerConstruct(level, entry.uuid(), handles.next(), entry.plot(), Frame.of(entry.pose()));
		construct.saved = entry;
		construct.motion(entry.velocity(), entry.spin());
		construct.live(lives(entry.bounds()));
		entry.columns().forEach(construct::take);
		add(construct);
		cover(construct, entry.bounds());
		arrivals.add(new Arrival(construct, arrived -> {
		}));
		return construct;
	}

	private boolean arrives(ServerConstruct construct) {
		return arrivals.stream().anyMatch(arrival -> arrival.construct == construct);
	}

	/** Загрузилась. Движок узнаёт о ней сразу: в этот же тик на неё уже могут встать. */
	private void arrive(Arrival arrival) {
		arrivals.remove(arrival);
		arrival.then.accept(arrival.construct);
		arrival.construct.changedAll();
		tell(arrival.construct);
	}

	/** Рассказывает движку, что в ней сменилось. */
	private void tell(ServerConstruct construct) {
		Physics physics = physicsNow();
		boolean born = !construct.embodied();
		construct.tell(physics.orders(), physics.book());
		track(construct);
		if (born && construct.embodied() && !construct.gone()) {
			light(construct);
			Crew.disembark(level, construct);
		}
	}

	/** Догружает её, не отпуская сервер, — как сама игра, когда ей прямо сейчас нужен чанк. */
	private void bring(ServerConstruct construct) {
		for (long column : new LongOpenHashSet(construct.around())) {
			level.getChunk(ChunkPos.getX(column), ChunkPos.getZ(column));
			level.waitForEntities(new ChunkPos(column), 0);
		}
		for (Arrival arrival : List.copyOf(arrivals)) {
			if (arrival.construct == construct) {
				arrive(arrival);
			}
		}
	}

	/** Поднимает с диска всех, кто лежит в этой коробке мира: туда сейчас поставят игрока. */
	private void rouse(AABB space) {
		for (Ledger.Entry entry : List.copyOf(ledger().resting.values())) {
			if (entry.bounds().intersects(space)) {
				wake(entry);
			}
		}
		for (Arrival arrival : List.copyOf(arrivals)) {
			if (arrival.construct.saved != null && arrival.construct.saved.bounds().intersects(space)) {
				bring(arrival.construct);
			}
		}
	}

	/** Кладёт конструкцию на диск вместе со всеми, кто на ней. */
	public void rest(ServerConstruct construct) {
		ledger().resting.put(construct.uuid, construct.entry());
		ledger().setDirty();
		Attached.untie(level, construct);
		Crew.embark(level, construct);
		drop(construct);
	}

	/** Сервер останавливается. Дальше чанки уйдут на диск в каком попало порядке, поэтому команда занимает свои места заранее. */
	public void stop() {
		for (ServerConstruct construct : all()) {
			if (construct.embodied()) {
				Crew.embark(level, construct);
			}
		}
	}

	// корабль, которого ждёт игрок

	private @Nullable ServerConstruct find(UUID uuid) {
		for (ServerConstruct construct : all()) {
			if (construct.uuid.equals(uuid)) {
				return construct;
			}
		}
		return null;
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
		return construct.embodied() ? construct : null;
	}

	/** Игрок возрождается у кровати на корабле: место — в мире, а сам корабль, если его тут нет, пора загрузить. */
	public @Nullable TeleportTransition home(TeleportTransition yard) {
		Vec3 at = yard.position();
		int plot = Yard.plot(Mth.floor(at.x), Mth.floor(at.z));
		for (Ledger.Entry entry : List.copyOf(ledger().resting.values())) {
			if (entry.plot() == plot) {
				wake(entry);
			}
		}
		ServerConstruct construct = onPlot(plot);
		if (construct == null) {
			return null;
		}
		if (!construct.embodied()) {
			bring(construct);
		}
		construct.called = level.getGameTime() + CALLED;
		Vec3 look = construct.frame().turnOut(Vec3.directionFromRotation(yard.xRot(), yard.yRot()));
		return yard.withPosition(construct.toWorld(at)).withRotation(Stance.yaw(look, yard.yRot()), Stance.pitch(look));
	}

	// что случилось в мире

	@Override
	public void changed(BlockPos pos) {
		if (Yard.contains(pos)) {
			ServerConstruct construct = at(pos.getX(), pos.getZ());
			if (construct != null) {
				construct.changed(SectionPos.asLong(pos));
			}
		} else if (physics != null) {
			physics.terrain().changed(SectionPos.asLong(pos));
		}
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

	/** Виден ли чанк двора игроку. */
	public boolean sees(ServerPlayer player, int chunkX, int chunkZ) {
		ServerConstruct construct = onPlot(Yard.plotOfChunk(chunkX, chunkZ));
		LongOpenHashSet given = construct == null ? null : construct.watchers.get(player);
		return given != null && given.contains(ChunkPos.asLong(chunkX, chunkZ));
	}

	/** Толкает конструкцию: импульс в кг·блок/с в точке мира. */
	public void strike(ServerConstruct construct, Vec3 impulse, Vec3 point) {
		physicsNow().orders().strike(construct.id, (float) impulse.x, (float) impulse.y, (float) impulse.z,
				Pose.fixed(point.x), Pose.fixed(point.y), Pose.fixed(point.z));
	}

	/** Задаёт скорости: блоков и радиан в секунду. */
	public void launch(ServerConstruct construct, Vec3 velocity, Vec3 spin) {
		physicsNow().orders().motion(construct.id, (float) velocity.x, (float) velocity.y, (float) velocity.z, (float) spin.x, (float) spin.y, (float) spin.z);
	}

	@Override
	public void close() {
		if (physics != null) {
			physics.close();
			physics = null;
		}
	}
}
