package dev.dragonfly.construct;

import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.ConstructData;
import dev.dragonfly.api.physics.Body;
import dev.dragonfly.block.BlockBook;
import dev.dragonfly.engine.protocol.CellMasses;
import dev.dragonfly.engine.protocol.CellShapes;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.engine.protocol.States;
import dev.dragonfly.entity.Visit;
import dev.dragonfly.entity.Walking;
import dev.dragonfly.net.DataPayload;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaterniondc;
import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;

/** Конструкция: блоки на своём месте двора и поза, по которой они видны и осязаемы в мире. Для чужих модов она — {@link dev.dragonfly.api.Construct}. */
public abstract class Construct implements dev.dragonfly.api.Construct, Nests.Settler, Hull {
	/** Бит в одной коробке секции и сами эти биты. */
	private static final int PART = 24, BOX = (1 << PART) - 1;

	/** Имя, которое переживает перезапуск и одинаково у всех; {@link #id} новый при каждой загрузке. */
	public final UUID uuid;
	/** Номер её тела в движке. Не повторяется никогда. */
	public final long id;
	public final int plot;
	/** Блок двора, нижний угол которого — нуль конструкции. */
	public final BlockPos zero;
	private final Level level;

	private Frame frame;
	/** Поза прошлого тика: от неё до нынешней едут те, кто на конструкции. */
	private Frame before;
	/** Коробка её блоков, от нуля, и то же без текущей воды. */
	private AABB box = new AABB(0, 0, 0, 0, 0, 0), solid = box;
	private AABB bounds = box;
	/** Столбцы чанков мира, в которых она записана у {@link Constructs}. */
	int columnLowX, columnLowZ, columnHighX = Integer.MIN_VALUE, columnHighZ;
	private final Nests.Spot spot = new Nests.Spot();

	/** Секции двора с блоками и коробка блоков в каждой, шесть чисел 0–15 по четыре бита; за ней — такая же без текущей воды. */
	private final Long2LongOpenHashMap sections = new Long2LongOpenHashMap();
	/** Секции, которые надо перечитать. */
	private final LongOpenHashSet changed = new LongOpenHashSet();
	/** Секции, где форма блоков меняется сама: их перечитывают каждый тик. */
	private final LongOpenHashSet restless = new LongOpenHashSet();
	/** Секции, где среди блоков может быть жидкость: бассейн, грядка, ступенька в воде. */
	private final LongOpenHashSet pools = new LongOpenHashSet();
	private Rooms rooms = Rooms.NONE;
	/** Что записали на ней моды. */
	protected final Satchel satchel;
	private final Works works = new Works();

	protected Construct(Level level, UUID uuid, long id, int plot, Frame frame) {
		this.level = level;
		this.uuid = uuid;
		this.id = id;
		this.plot = plot;
		this.frame = frame;
		before = frame;
		zero = Yard.zero(plot, level.getMinY(), level.getHeight());
		satchel = new Satchel(level.registryAccess());
	}

	@Override
	public final UUID uuid() {
		return uuid;
	}

	@Override
	public Level level() {
		return level;
	}

	/** Готова ли она: все её блоки здесь, и движок о ней знает. О прочих моды не узнают. */
	public abstract boolean ready();

	@Override
	public Frame frame() {
		return frame;
	}

	/** Поза прошлого тика. */
	public Frame before() {
		return before;
	}

	/** Коробка её блоков, от нуля. */
	@Override
	public AABB box() {
		return box;
	}

	/** То же без текущей воды: до этих пор она и может растечься. */
	public AABB solid() {
		return solid;
	}

	/** Прямая коробка мира, внутри которой вся конструкция. */
	@Override
	public AABB bounds() {
		return bounds;
	}

	@Override
	public final Nests.Spot spot() {
		return spot;
	}

	/** Новый тик: из прежней позы она переходит в эту. */
	protected void advance(Frame next) {
		before = frame;
		if (next != frame) {
			place(next);
		}
	}

	protected void place(Frame frame) {
		this.frame = frame;
		bounds = frame.out(box);
	}

	/** Последняя поза, известная с сервера: в ней отсчитаны места существ в его пакетах. */
	public Frame known() {
		return frame;
	}

	/** Спит ли её тело: оно неподвижно, и движок его не считает. */
	@Override
	public boolean asleep() {
		return false;
	}

	/** Движется ли она в этом тике. */
	public boolean moving() {
		return before != frame;
	}

	/** Куда за этот тик она увезла точку мира, которая ехала вместе с ней. */
	public Vec3 ridden(Vec3 at) {
		if (before == frame) {
			return at;
		}
		Vec3 local = before.in(at.x, at.y, at.z);
		return frame.out(local.x, local.y, local.z);
	}

	/** Несут ли её грави-пушкой: такая ничего не ломает и никого не ранит. */
	public boolean carried() {
		return false;
	}

	/** Несёт ли её он. */
	public boolean carriedBy(Entity entity) {
		return false;
	}

	/** Замерла ли она вместе со всеми, кто на ней: мир вокруг не тикает. */
	public boolean frozen() {
		return false;
	}

	@Override
	public boolean ticking() {
		return !frozen();
	}

	/** Угловая скорость, радиан в секунду, в осях мира. */
	public abstract Vec3 spin();

	/** Центр масс в осях конструкции, от её нуля. */
	public abstract Vec3 center();

	@Override
	public Vec3 velocityAt(Vec3 at) {
		Vec3 middle = center();
		return velocity().add(spin().cross(Constructs.toWorld(level, at).subtract(frame.out(middle.x, middle.y, middle.z))));
	}

	/** Сколько тиков сервера прошло для неё за этот тик: у игрока часы подводятся, и время конструкций идёт чуть неровно. */
	public double pace() {
		return 1;
	}

	/** Скорость этого места конструкции, блоков за тик сервера: средняя за весь тик. */
	@Override
	public Vec3 speed(Vec3 at) {
		return speed(at, before, frame, 1);
	}

	/** То же, но к концу тика. Если она во что-то врезалась посреди тика, средняя скорость этого ещё не покажет. */
	public Vec3 speedNow(Vec3 at) {
		return speed(at);
	}

	/** То же, если за {@code ticks} она перешла из одной позы в другую. */
	protected static Vec3 speed(Vec3 at, Frame from, Frame to, double ticks) {
		if (from == to) {
			return Vec3.ZERO;
		}
		Vec3 local = to.in(at.x, at.y, at.z);
		return at.subtract(from.out(local.x, local.y, local.z)).scale(1 / ticks);
	}

	// жидкости

	/** Её корпус изнутри: где сухо, а где натекло. Известен с тех пор, как рядом с ней или в ней была жидкость. */
	public Rooms rooms() {
		return rooms;
	}

	protected void rooms(Rooms now) {
		rooms = now;
	}

	/** Может ли среди её блоков быть жидкость. */
	public boolean pools() {
		return !pools.isEmpty();
	}

	/** Есть ли в ней хоть какая-то жидкость: среди блоков или в отсеках. */
	public boolean wet() {
		return !pools.isEmpty() || rooms.wet();
	}

	/** Что внутри неё в этой клетке двора: номер отсека, {@link Rooms#WALL} или {@link Rooms#OUT}. */
	public int room(BlockPos yard) {
		return rooms.at(yard.getX() - zero.getX(), yard.getY() - zero.getY(), yard.getZ() - zero.getZ());
	}

	/** На какой высоте мира поверхность этой жидкости. */
	public double surface(Rooms.Fill fill) {
		Vec3 middle = rooms.room(fill.room()).middle();
		return frame.out(middle.x, middle.y, middle.z).y + fill.level();
	}

	// блоки

	protected abstract @Nullable LevelChunk chunk(int x, int z);

	/** В клетке двора теперь такой блок. */
	public void changed(BlockPos pos, BlockState now) {
		changed(SectionPos.asLong(pos));
	}

	/** В секции двора сменился блок. */
	public void changed(long section) {
		changed.add(section);
	}

	/** Чанк двора пришёл или ушёл. */
	protected void changedColumn(int chunkX, int chunkZ) {
		for (int y = level.getMinSectionY(); y <= level.getMaxSectionY(); y++) {
			changed.add(SectionPos.asLong(chunkX, y, chunkZ));
		}
	}

	/** В этой секции двора сменились блоки, и занимают они такую коробку. */
	protected void occupied(Orders orders, SectionPos at, int box) {
	}

	/** Секции двора, где есть блоки. */
	protected LongSet occupied() {
		return sections.keySet();
	}

	/** Перебирает её блоки, подходящие под условие, и те, что появились в этот же тик. Место — одно и то же, изменчивое. */
	protected void each(Predicate<BlockState> which, BiConsumer<BlockPos, BlockState> then) {
		LongOpenHashSet places = new LongOpenHashSet(sections.keySet());
		places.addAll(changed);
		each(places, which, then);
	}

	/** То же, но только в этих секциях двора. */
	protected void each(LongSet places, Predicate<BlockState> which, BiConsumer<BlockPos, BlockState> then) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (long key : places) {
			SectionPos at = SectionPos.of(key);
			LevelChunk chunk = chunk(at.x(), at.z());
			int index = level.getSectionIndexFromSectionY(at.y());
			LevelChunkSection section = chunk == null || index < 0 || index >= level.getSectionsCount() ? null : chunk.getSection(index);
			if (section == null || section.hasOnlyAir() || !section.maybeHas(which)) {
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

	@Override
	public void forEachBlock(BiConsumer<BlockPos, BlockState> each) {
		if (exists()) {
			each(state -> !state.isAir() && !runs(state), (pos, state) -> each.accept(pos.immutable(), state));
		}
	}

	protected void forgetBlocks() {
		sections.clear();
		changed.clear();
		restless.clear();
		pools.clear();
	}

	/** Не осталось ли ни одного блока. */
	protected boolean hollow() {
		return sections.isEmpty() && changed.isEmpty();
	}

	/** Есть ли что рассказать движку. */
	protected boolean hasNews() {
		changed.addAll(restless);
		return !changed.isEmpty();
	}

	/** Рассказывает движку о секциях, где что-то сменилось, и перемеряет коробку. */
	protected void tell(Orders orders, BlockBook book) {
		boolean grown = false;
		for (long key : changed) {
			SectionPos at = SectionPos.of(key);
			LevelChunk chunk = chunk(at.x(), at.z());
			int index = level.getSectionIndexFromSectionY(at.y());
			if (index < 0 || index >= level.getSectionsCount()) {
				continue;
			}
			LevelChunkSection section = chunk == null ? null : chunk.getSection(index);
			SectionPos own = section(at);
			if (section == null || section.hasOnlyAir()) {
				restless.remove(key);
				pools.remove(key);
				if (sections.containsKey(key)) {
					sections.remove(key);
					grown = true;
					orders.section(id, own.x(), own.y(), own.z(), book.air(), CellShapes.NONE, CellMasses.NONE);
				}
				continue;
			}
			long box = box(section);
			boolean first = !sections.containsKey(key);
			occupied(orders, at, (int) box & BOX);
			grown |= first || sections.get(key) != box;
			sections.put(key, box);
			States states = book.states(section);
			orders.section(id, own.x(), own.y(), own.z(), states, book.shapes(section, states, at), CellMasses.NONE);
			if (book.restless()) {
				restless.add(key);
			} else {
				restless.remove(key);
			}
			if (section.maybeHas(state -> !state.getFluidState().isEmpty())) {
				pools.add(key);
			} else {
				pools.remove(key);
			}
		}
		changed.clear();
		if (grown && !sections.isEmpty()) {
			measure();
		}
	}

	/** Две коробки блоков секции, в каждой — нижний и верхний угол, оба входят. Пустая вывернута: низ у неё выше верха. */
	private static long box(LevelChunkSection section) {
		int[] all = {15, 15, 15, 0, 0, 0}, solid = all.clone();
		for (int i = 0; i < 4096; i++) {
			int x = i & 15, y = i >> 8, z = i >> 4 & 15;
			BlockState state = section.getBlockState(x, y, z);
			if (!state.isAir()) {
				widen(all, x, y, z);
				if (!runs(state)) {
					widen(solid, x, y, z);
				}
			}
		}
		return pack(all) | pack(solid) << PART;
	}

	private static void widen(int[] box, int x, int y, int z) {
		box[0] = Math.min(box[0], x);
		box[1] = Math.min(box[1], y);
		box[2] = Math.min(box[2], z);
		box[3] = Math.max(box[3], x);
		box[4] = Math.max(box[4], y);
		box[5] = Math.max(box[5], z);
	}

	private static long pack(int[] box) {
		return box[0] | box[1] << 4 | box[2] << 8 | box[3] << 12 | box[4] << 16 | box[5] << 20;
	}

	/** Течёт ли здесь вода из источника: сама по себе она не блок. */
	static boolean runs(BlockState state) {
		return state.liquid() && !state.getFluidState().isSource();
	}

	private void measure() {
		box = union(0, box);
		solid = union(PART, box);
		place(frame);
	}

	/** Общая коробка всех секций; {@code none} — если все пусты. */
	private AABB union(int shift, AABB none) {
		int lowX = Integer.MAX_VALUE, lowY = Integer.MAX_VALUE, lowZ = Integer.MAX_VALUE;
		int highX = Integer.MIN_VALUE, highY = Integer.MIN_VALUE, highZ = Integer.MIN_VALUE;
		for (var entry : sections.long2LongEntrySet()) {
			int part = (int) (entry.getLongValue() >> shift) & BOX;
			if ((part & 15) > (part >> 12 & 15)) {
				continue;
			}
			SectionPos at = section(SectionPos.of(entry.getLongKey()));
			lowX = Math.min(lowX, at.minBlockX() + (part & 15));
			lowY = Math.min(lowY, at.minBlockY() + (part >> 4 & 15));
			lowZ = Math.min(lowZ, at.minBlockZ() + (part >> 8 & 15));
			highX = Math.max(highX, at.minBlockX() + (part >> 12 & 15) + 1);
			highY = Math.max(highY, at.minBlockY() + (part >> 16 & 15) + 1);
			highZ = Math.max(highZ, at.minBlockZ() + (part >> 20 & 15) + 1);
		}
		return lowX > highX ? none : new AABB(lowX, lowY, lowZ, highX, highY, highZ);
	}

	// места

	/** Точка двора — где она в мире. */
	@Override
	public Vec3 toWorld(double x, double y, double z) {
		return frame.out(x - zero.getX(), y - zero.getY(), z - zero.getZ());
	}

	@Override
	public Vec3 toWorld(Vec3 yard) {
		return toWorld(yard.x, yard.y, yard.z);
	}

	/** Точка мира — где она во дворе. */
	@Override
	public Vec3 toYard(double x, double y, double z) {
		return frame.in(x, y, z).add(zero.getX(), zero.getY(), zero.getZ());
	}

	@Override
	public Vec3 toYard(Vec3 world) {
		return toYard(world.x, world.y, world.z);
	}

	@Override
	public Vec3 turnToWorld(Vec3 way) {
		return frame.turnOut(way);
	}

	@Override
	public Vec3 turnToYard(Vec3 way) {
		return frame.turnIn(way);
	}

	@Override
	public Quaterniondc turn() {
		return frame.turn();
	}

	@Override
	public Matrix4f matrix(BlockPos yard, Vec3 world) {
		if (Yard.plot(yard.getX(), yard.getZ()) != plot) {
			throw new IllegalArgumentException("Это не её блок: " + yard.toShortString());
		}
		Vec3 at = toWorld(yard.getX(), yard.getY(), yard.getZ()).subtract(world);
		return new Matrix4f().translationRotate((float) at.x, (float) at.y, (float) at.z, new Quaternionf(turn()));
	}

	@Override
	public AABB yard() {
		return box.move(zero);
	}

	public AABB toYard(AABB world) {
		return frame.in(world).move(zero);
	}

	public AABB toWorld(AABB yard) {
		return frame.out(yard.move(-zero.getX(), -zero.getY(), -zero.getZ()));
	}

	/** Номер секции двора от нуля конструкции. */
	public SectionPos section(SectionPos yard) {
		return SectionPos.of(yard.x() - (zero.getX() >> 4), yard.y() - (zero.getY() >> 4), yard.z() - (zero.getZ() >> 4));
	}

	// что говорят о ней моды

	@Override
	public <T> T get(ConstructData<T> data) {
		return satchel.get((Datum<T>) data);
	}

	/** Сервер рассказал, что на ней записано. */
	public void heard(DataPayload news) {
		satchel.heard(news);
	}

	/** С какой силой работают её устройства. */
	public Works works() {
		return works;
	}

	@Override
	public <T> void set(ConstructData<T> data, T value) {
		throw away();
	}

	@Override
	public Body body() {
		throw away();
	}

	@Override
	public List<dev.dragonfly.api.Construct> connected() {
		throw away();
	}

	@Override
	public dev.dragonfly.api.Construct split(Iterable<BlockPos> blocks) throws AssemblyException {
		throw away();
	}

	@Override
	public void land() throws AssemblyException {
		throw away();
	}

	@Override
	public void land(ServerPlayer who) throws AssemblyException {
		throw away();
	}

	@Override
	public boolean landing() {
		return false;
	}

	@Override
	public void cover(AABB yard) {
	}

	@Override
	public void among(Entity entity, Runnable action) {
		Visit.one(entity, this, action);
	}

	@Override
	public void reach(Entity entity, Runnable action) {
		try (Visit visit = Visit.reach(entity, this)) {
			action.run();
		}
	}

	@Override
	public void carry(Entity entity) {
		Walking walking = Constructs.of(level).walking();
		if (walking != null && entity.level() == level) {
			walking.perch(entity, this);
		}
	}

	@Override
	public void place(BlockPos block, BlockPos at, Rotation turn) throws AssemblyException {
		throw away();
	}

	@Override
	public void crumble() {
		throw away();
	}

	@Override
	public void remove() {
		throw away();
	}

	private static UnsupportedOperationException away() {
		return new UnsupportedOperationException("Это умеет только сервер, а здесь — конструкция, какой её видит игрок: проверьте level.isClientSide()");
	}

	@Override
	public String toString() {
		return "Construct[" + uuid + " в " + level.dimension().identifier() + "]";
	}
}
