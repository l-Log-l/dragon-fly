package dev.dragonfly.construct;

import dev.dragonfly.block.BlockBook;
import dev.dragonfly.engine.protocol.Moved;
import dev.dragonfly.engine.protocol.Orders;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Конструкция на сервере: её чанки во дворе держит билет, тело живёт в движке. */
public final class ServerConstruct extends Construct {
	/** Имя, которое переживает перезапуск; {@link #id} новый при каждой загрузке. */
	public final UUID uuid;
	private final ServerLevel level;

	/** Чанки двора, на которые взят билет: с её блоками и те, к краю которых блоки подошли вплотную. */
	private final LongOpenHashSet columns = new LongOpenHashSet();
	/** Кто её видит и какие её чанки уже отданы ему на отправку. */
	final Map<ServerPlayer, LongOpenHashSet> watchers = new HashMap<>();

	private Vec3 velocity = Vec3.ZERO;
	private Vec3 spin = Vec3.ZERO;
	private boolean asleep;
	/** Живёт ли она вместе с миром вокруг. Иначе её только видно: стоит, где стояла, и ничего в ней не тикает, как и в чанках рядом. */
	private boolean live;
	/** Сколько осмотров подряд она никому не нужна. */
	int lonely;
	/** До этого тика её ждёт тот, кто позвал. */
	long called;
	/** Чанки мира под ней, на которые взят билет, и углы их прямоугольника. */
	final LongOpenHashSet hull = new LongOpenHashSet();
	int hullLowX, hullLowZ, hullHighX = Integer.MIN_VALUE, hullHighZ;

	/** Сдвинулась ли с прошлой рассылки. */
	boolean moved = true;
	/** Есть ли её тело в движке. */
	private boolean embodied;
	/** Запись, из которой её поднимают; {@code null}, когда тело уже есть. */
	Ledger.@Nullable Entry saved;
	/** Номер конструкции, от которой она отвалилась в этом тике; 0 — ни от какой. */
	long from;

	ServerConstruct(ServerLevel level, UUID uuid, long id, int plot, Frame frame) {
		super(level, id, plot, frame);
		this.level = level;
		this.uuid = uuid;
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

	@Override
	public boolean asleep() {
		return asleep;
	}

	void motion(Vec3 velocity, Vec3 spin) {
		this.velocity = velocity;
		this.spin = spin;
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

	void release() {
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
		saved = null;
		super.tell(orders, book);
		// скорость — у центра масс, а он на месте, только когда есть блоки
		orders.motion(id, (float) velocity.x, (float) velocity.y, (float) velocity.z, (float) spin.x, (float) spin.y, (float) spin.z);
		if (!live) {
			orders.hold(id, true);
		}
	}

	/** Что о ней записать на диск; {@code null} — она ещё не родилась. */
	Ledger.@Nullable Entry entry() {
		return embodied ? new Ledger.Entry(uuid, plot, frame().pose(), velocity, spin, bounds(), List.copyOf(columns)) : saved;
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
		embodied = false;
		forgetBlocks();
		changedAll();
	}

	void moved(Moved now) {
		velocity = new Vec3(now.velocityX, now.velocityY, now.velocityZ);
		spin = new Vec3(now.spinX, now.spinY, now.spinZ);
		asleep = now.asleep;
		moved = true;
		advance(Frame.of(now.pose));
	}
}
