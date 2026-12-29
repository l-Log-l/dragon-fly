package dev.dragonfly.client;

import dev.dragonfly.api.client.ClientConstructEvents;
import dev.dragonfly.block.BlockBook;
import dev.dragonfly.client.light.Shine;
import dev.dragonfly.client.render.Ghost;
import dev.dragonfly.client.render.Swap;
import dev.dragonfly.client.render.Swaps;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.construct.Placement;
import dev.dragonfly.construct.Works;
import dev.dragonfly.engine.EngineWorld;
import dev.dragonfly.engine.protocol.Settings;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.entity.Walking;
import dev.dragonfly.net.AppearPayload;
import dev.dragonfly.net.BeaconPayload;
import dev.dragonfly.net.BlowPayload;
import dev.dragonfly.net.DataPayload;
import dev.dragonfly.net.DuskPayload;
import dev.dragonfly.net.GripPayload;
import dev.dragonfly.net.LandPayload;
import dev.dragonfly.net.LiftPayload;
import dev.dragonfly.net.MotionPayload;
import dev.dragonfly.net.RidePayload;
import dev.dragonfly.net.RoomsPayload;
import dev.dragonfly.net.VanishPayload;
import dev.dragonfly.net.WavePayload;
import dev.dragonfly.net.WorkPayload;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.HashCommon;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Конструкции, которые видит игрок. */
public final class ClientConstructs extends Constructs<ClientConstruct> implements AutoCloseable {
	private static final Logger LOG = LoggerFactory.getLogger("dragonfly/client");
	/** Чаще, чем раз в столько тиков, движку заново всё не рассказывают: не помогло сейчас — не поможет и тиком позже. */
	private static final int AGAIN = 200;
	/** Столько тиков экран загрузки ждёт того, на чём игрок сидит. Приходит оно сразу за кораблём, а не пришло — игроку его и не покажут. */
	private static final int PATIENCE = 20;
	/** Столько тиков перенесённый игрок ждёт блоков корабля. Не пришли за пять секунд — хуже стоять посреди неба, чем упасть. */
	private static final int BOARD = 100;
	/** Столько тиков помнят погибшую: вести о её осколках ждут, пока экран дойдёт до того мига, а чья это была клетка, знает только она. */
	private static final int MEMORY = 40;

	private final ClientLevel level;
	private final Clock clock = new Clock();
	/** Был ли с прошлого тика кадр. */
	private boolean drawn = true;
	/** Сколько тиков прожил этот мир и какая доля следующего прошла к этому кадру. */
	private long ticks;
	private float part;
	private final Walking walking;
	/** Чанки двора: у самой игры есть место только для чанков вокруг игрока. Цвет травы здесь спрашивают и фоновые потоки. */
	private final Map<Long, LevelChunk> chunks = new ConcurrentHashMap<>();
	/** Они же по местам двора: свои чанки конструкция ищет каждый кадр, и перебирать ради этого чужие нельзя. Только для главного потока. */
	private final Int2ObjectOpenHashMap<List<LevelChunk>> plots = new Int2ObjectOpenHashMap<>();
	/** Кусок, который отвалился от конструкции, а его блоки ещё не пришли: игрок пересядет на него, когда будет на что. */
	private record Parted(ClientConstruct whole, ClientConstruct piece) {
	}

	private final List<Parted> parted = new ArrayList<>();
	/** Где в мире клетки кораблей, которых отсюда не видно: к ним ведут компасы. */
	private final Map<BlockPos, BlockPos> beacons = new HashMap<>();
	/** Севшие конструкции, чьих блоков мир ещё не показывает. */
	private final List<Ghost> ghosts = new ArrayList<>();
	/** Только что собранные, на чьём месте ещё видно блоки мира. */
	private final Swaps swaps = new Swaps();

	private record Late(ClientConstruct construct, long until) {
	}

	/** Те, кого только что не стало. */
	private final List<Late> late = new ArrayList<>();
	/** Корабль, на который игрока перенесли, а блоков его ещё нет, и до какого тика их ждать; 0 — никакой. */
	private long boarding, patience;
	/** Где был этот корабль, когда игрока переносили; {@code null}, если игрок его уже видит. */
	private @Nullable Frame then;
	/** Сидит ли игрок по словам сервера и сколько тиков он уже ждёт того, на чём сидит. */
	private boolean seated;
	private int waited;
	/** Мир движка: он знает формы и позы конструкций, но сам ничего не двигает. */
	private @Nullable EngineWorld world;
	private @Nullable BlockBook book;
	/** Пропустил ли движок какой-нибудь приказ и с какого тика ему снова можно рассказать всё заново. */
	private boolean doubted;
	private long again;

	public ClientConstructs(ClientLevel level) {
		super(level);
		this.level = level;
		walking = new Walking(level, this) {
			@Override
			protected boolean waits(Entity entity) {
				LocalPlayer player = Minecraft.getInstance().player;
				return player != null && entity == player.getRootVehicle() && (!player.connection.hasClientLoaded() || boards());
			}

			@Override
			protected void struck(Entity entity, Hit hit) {
				LocalPlayer player = Minecraft.getInstance().player;
				if (player != null && entity == player.getRootVehicle() && ClientPlayNetworking.canSend(BlowPayload.TYPE)) {
					long wall = hit.wall() == null ? 0 : hit.wall().id;
					ClientPlayNetworking.send(new BlowPayload(wall, hit.normal(), (float) hit.closing(), hit.coming() < hit.closing() / 2));
				}
			}
		};
	}

	public static ClientConstructs of(ClientLevel level) {
		return (ClientConstructs) ((Holder) level).dragonfly$constructs();
	}

	public ClientLevel level() {
		return level;
	}

	// вести с сервера

	void appear(AppearPayload payload) {
		ClientConstruct old = get(payload.motion().id());
		if (old != null) {
			drop(old);
			farewell(old);
		}
		ClientConstruct construct = new ClientConstruct(this, payload);
		ClientConstruct whole = get(payload.from());
		if (whole != null) {
			construct.parted(whole);
			parted.add(new Parted(whole, construct));
			swaps.forEach(swap -> swap.part(whole, construct));
		}
		add(construct);
		for (LevelChunk chunk : chunksOf(construct.plot)) {
			construct.changedColumn(chunk.getPos().x, chunk.getPos().z);
		}
		LocalPlayer player = Minecraft.getInstance().player;
		if (construct.id == boarding && then != null && player != null) {
			walking.board(player, construct, then);
			then = null;
		}
	}

	/** Её только что собрали из блоков мира. Что их там больше нет, игра ещё не знает. */
	void lift(LiftPayload payload) {
		ClientConstruct construct = get(payload.id());
		if (construct != null) {
			swaps.add(new Swap(level, construct, payload.box(), now()));
		}
	}

	/** Свет её чанков ещё не верен — или уже пришёл. Он ждёт своей очереди, и пометку снимают после него. */
	void dusk(DuskPayload payload) {
		ClientConstruct construct = get(payload.id());
		if (construct != null && payload.on()) {
			construct.dusk = true;
		} else if (construct != null) {
			level.queueLightUpdate(() -> construct.dusk = false);
		}
	}

	void motion(MotionPayload payload) {
		clock.heard(payload.step(), !payload.motions().isEmpty());
		for (MotionPayload.Motion motion : payload.motions()) {
			ClientConstruct construct = get(motion.id());
			if (construct != null) {
				construct.heard(payload.step(), motion);
			}
		}
	}

	/** Моды показали, что записали на ней. */
	void data(DataPayload payload) {
		ClientConstruct construct = get(payload.body());
		if (construct != null) {
			construct.heard(payload);
		}
	}

	/** Её устройства стали работать иначе. */
	void work(WorkPayload payload) {
		ClientConstruct construct = get(payload.body());
		if (construct != null) {
			payload.works().forEach(work -> construct.works().set(new Works.Place(work.cell(), work.slot()), work.force()));
		}
	}

	/** Корпус конструкции изнутри. */
	void rooms(RoomsPayload payload) {
		ClientConstruct construct = get(payload.id());
		if (construct != null) {
			construct.heard(payload);
		}
	}

	/** По ней пошла волна: её собрали или вот-вот посадят. */
	void wave(WavePayload payload) {
		ClientConstruct construct = get(payload.id());
		if (construct != null) {
			construct.wave(new Ripple(construct, payload.wave(), payload.age(), now()));
		}
	}

	/** Её взяли грави-пушкой, отпустили или закрепили. */
	void grip(GripPayload payload) {
		ClientConstruct construct = get(payload.body());
		if (construct != null) {
			construct.grip(payload);
			GunView.get().heard(construct, payload);
		}
	}

	/** Часы, по которым идут волны и лучи, в тиках. */
	public double now() {
		return ticks + part;
	}

	/** Какой шаг сервера сейчас на экране. По нему показывают и всё, что должно идти с конструкциями в ногу. */
	public double shown() {
		return isEmpty() ? Double.POSITIVE_INFINITY : clock.now();
	}

	/** Показан ли уже этот шаг сервера. */
	boolean shows(int step) {
		return shown() >= step;
	}

	void vanish(VanishPayload payload) {
		ClientConstruct construct = get(payload.id());
		if (construct != null) {
			drop(construct);
			construct.perish();
			farewell(construct);
			late.add(new Late(construct, ticks + MEMORY));
		}
	}

	/** Чьи блоки лежат в этом столбце двора или лежали только что; {@code null} — ничьи, это сам мир. */
	public @Nullable ClientConstruct whose(double x, double z) {
		int plot = Yard.plot(Mth.floor(x), Mth.floor(z));
		ClientConstruct construct = onPlot(plot);
		if (construct == null) {
			for (Late one : late) {
				if (one.construct.plot == plot) {
					return one.construct;
				}
			}
		}
		return construct;
	}

	void beacon(BeaconPayload payload) {
		payload.world().ifPresentOrElse(at -> beacons.put(payload.yard(), at), () -> beacons.remove(payload.yard()));
	}

	/** Где в мире эта клетка двора; {@code null} — корабля не видно, и сервер о нём не сказал. */
	public @Nullable BlockPos where(BlockPos yard) {
		ClientConstruct construct = at(yard.getX(), yard.getZ());
		return construct == null ? beacons.get(yard) : BlockPos.containing(construct.toWorld(Vec3.atCenterOf(yard)));
	}

	/** Конструкция села: её блоки — уже блоки мира. Кто стоял на ней, стоит теперь на них. */
	void land(LandPayload payload) {
		ClientConstruct construct = get(payload.id());
		if (construct == null) {
			return;
		}
		Placement place = new Placement(construct.zero, payload.turn(), payload.to());
		walking.land(construct, place.frame());
		forget(construct);
		construct.settle(place.frame());
		farewell(construct);
		ghosts.add(new Ghost(construct, place));
	}

	/** Рассказывает модам о тех, кто теперь здесь целиком. */
	private void greet() {
		for (ClientConstruct construct : all()) {
			if (!construct.greeted && construct.ready()) {
				construct.greeted = true;
				ClientConstructEvents.APPEARED.invoker().appeared(construct);
			}
		}
	}

	/** И о той, кого больше нет. */
	private static void farewell(ClientConstruct construct) {
		if (construct.greeted) {
			construct.greeted = false;
			ClientConstructEvents.GONE.invoker().gone(construct);
		}
	}

	public List<Ghost> ghosts() {
		return ghosts;
	}

	public Swaps swaps() {
		return swaps;
	}

	private void bury(Predicate<Ghost> which) {
		ghosts.stream().filter(which).forEach(Ghost::close);
		ghosts.removeIf(which);
	}

	/** Существо едет с конструкцией. */
	void ride(RidePayload payload) {
		Entity entity = level.getEntity(payload.entity());
		if (entity instanceof LocalPlayer) {
			seated = payload.seated();
			if (payload.placed().isPresent()) {
				boarding = payload.host();
				patience = ticks + BOARD;
				then = get(boarding) == null ? Frame.of(payload.placed().get()) : null;
			} else if (payload.host() != boarding) {
				boarding = 0;
			}
		}
		if (entity != null) {
			walking.told(entity, payload.host(), payload.fresh());
		}
	}

	/** Перенесли ли игрока на корабль раньше, чем пришли его блоки: сквозь такую палубу он бы упал, поэтому ждёт. Но не вечно. */
	private boolean boards() {
		ClientConstruct construct = get(boarding);
		if (construct != null && construct.whole() || ticks > patience) {
			boarding = 0;
		}
		return boarding != 0;
	}

	/** Пора ли игроку ожить: корабль, на котором он появился, уже под ним, как и лодка, в которой он сидел. Спрашивают раз в тик. */
	public boolean ready(LocalPlayer player) {
		long id = Ride.told(player);
		ClientConstruct construct = get(id);
		return id == 0 || construct != null && construct.whole() && (!seated || player.isPassenger() || ++waited > PATIENCE);
	}

	private void drop(ClientConstruct construct) {
		construct.model.close();
		forget(construct);
	}

	private void forget(ClientConstruct construct) {
		if (world != null) {
			construct.leave(world.orders());
		}
		remove(construct);
		swaps.forEach(swap -> swap.leave(construct));
	}

	@Override
	public int brightness(BlockPos pos, int dark, int light) {
		if (isEmpty()) {
			return light;
		}
		int here = LevelRenderer.getLightColor(level, pos);
		return Math.max(LightTexture.block(here), LightTexture.sky(here) - dark);
	}

	// тик

	/** Начало тика, раньше всех существ: они пойдут уже по новым позам. */
	void tick() {
		ticks++;
		part = 0;
		clock.tick(drawn);
		drawn = false;
		bury(Ghost::over);
		late.removeIf(one -> one.until < ticks);
		if (isEmpty()) {
			return;
		}
		world().follow();
		for (ClientConstruct construct : all()) {
			construct.advance(clock);
			construct.tint.tick();
			construct.tick(now());
		}
		tellAll();
		mend();
		greet();
		parted.removeIf(one -> {
			if (one.piece.whole()) {
				walking.part(one.whole, one.piece);
			}
			return one.piece.whole() || get(one.piece.id) != one.piece;
		});
		walking.carry();
	}

	/** Говорит движку, куда всё перешло и что сменилось. */
	private void tellAll() {
		EngineWorld world = world();
		for (ClientConstruct construct : all()) {
			construct.move(world.orders());
			tell(construct);
			track(construct);
		}
		world.obey();
	}

	/**
	 * Движок пропустил приказ — значит, знает не всё, что видит игрок, и сквозь такую палубу можно провалиться. Такого не должно быть, но
	 * если случилось, об этом останется запись, а движок узнает всё заново.
	 */
	private void mend() {
		doubted |= world.refused() > 0;
		if (!doubted || ticks < again) {
			return;
		}
		LOG.warn("Движок игрока пропустил приказ, рассказываю ему о кораблях заново: {}", String.join("; ", world.troubles()));
		doubted = false;
		again = ticks + AGAIN;
		world.close();
		world = null;
		tellAll();
	}

	@Override
	public Walking walking() {
		return walking;
	}

	@Override
	public @Nullable EngineWorld engine() {
		if (world != null) {
			renew();
		}
		return world;
	}

	@Override
	protected void tell(ClientConstruct construct) {
		super.tell(construct);
		construct.tell(world.orders(), book);
	}

	// кадр

	/** Начался кадр между тиками: конструкции встают туда, где их сейчас видно. */
	void show(float part) {
		this.part = part;
		drawn = true;
		for (ClientConstruct construct : all()) {
			if (!construct.whole() && construct.arrived()) {
				// она вся здесь, и показать её можно, не дожидаясь тика
				construct.embody(world().orders(), construct.frame());
				tell(construct);
			}
			construct.show(part);
			track(construct);
		}
		greet();
	}

	/** Какая доля тика прошла к этому кадру. */
	public float part() {
		return part;
	}

	void hide() {
		for (ClientConstruct construct : all()) {
			construct.hide();
			track(construct);
		}
	}

	private EngineWorld world() {
		if (world == null) {
			Settings settings = new Settings();
			settings.bottom = level.getMinSectionY();
			settings.top = level.getMaxSectionY() + 1;
			settings.threads = 1;
			world = new EngineWorld(settings, this::introduce);
			introduce();
		}
		return world;
	}

	/** Свойства блоков сменились. */
	void refresh() {
		if (world != null) {
			book.retell();
			world.orders().refresh();
		}
	}

	/** Рассказывает пустому миру движка обо всём, что есть. */
	private void introduce() {
		book = new BlockBook(level, world.orders());
		all().forEach(ClientConstruct::disembody);
		for (LevelChunk chunk : chunks.values()) {
			changedColumn(chunk.getPos().x, chunk.getPos().z);
		}
	}

	// чанки двора

	public @Nullable LevelChunk chunk(int x, int z) {
		return chunks.get(key(x, z));
	}

	/** Место в {@link #chunks}. Места двора стоят ровными рядами, и по самим номерам все его чанки попали бы в одну и ту же горсть ячеек. */
	private static long key(int x, int z) {
		return HashCommon.mix(ChunkPos.asLong(x, z));
	}

	List<LevelChunk> chunksOf(int plot) {
		return plots.getOrDefault(plot, List.of());
	}

	/** Пришёл чанк двора — тот же пакет, что и для обычных. */
	public LevelChunk receive(int x, int z, FriendlyByteBuf blocks, Map<Heightmap.Types, long[]> heights,
			Consumer<ClientboundLevelChunkPacketData.BlockEntityTagOutput> blockEntities) {
		ChunkPos pos = new ChunkPos(x, z);
		LevelChunk chunk = chunk(x, z);
		if (chunk == null) {
			chunk = new LevelChunk(level, pos);
			chunk.replaceWithPacketData(blocks, heights, blockEntities);
			chunks.put(key(x, z), chunk);
			plots.computeIfAbsent(Yard.plotOfChunk(x, z), plot -> new ArrayList<>()).add(chunk);
		} else {
			chunk.replaceWithPacketData(blocks, heights, blockEntities);
		}
		level.onChunkLoaded(pos);
		changedColumn(x, z);
		return chunk;
	}

	public void drop(ChunkPos pos) {
		LevelChunk chunk = chunks.remove(key(pos.x, pos.z));
		if (chunk != null) {
			int plot = Yard.plotOfChunk(pos.x, pos.z);
			List<LevelChunk> its = plots.get(plot);
			its.remove(chunk);
			if (its.isEmpty()) {
				plots.remove(plot);
			}
			bury(ghost -> ghost.construct.plot == plot);
			level.unload(chunk);
			changedColumn(pos.x, pos.z);
		}
	}

	private void changedColumn(int x, int z) {
		ClientConstruct construct = onPlot(Yard.plotOfChunk(x, z));
		if (construct != null) {
			construct.changedColumn(x, z);
		}
	}

	/** Игрок ушёл из этого мира. */
	@Override
	public void close() {
		inhabit(false);
		swaps.close();
		for (ClientConstruct construct : List.copyOf(all())) {
			construct.model.close();
			remove(construct);
			farewell(construct);
		}
		ghosts.forEach(Ghost::close);
		ghosts.clear();
		late.clear();
		Shine.leave();
		if (world != null) {
			world.close();
			world = null;
		}
	}
}
