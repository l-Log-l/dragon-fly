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

	/** Столбцы чанков, на которые взят билет. */
	private final LongOpenHashSet columns = new LongOpenHashSet();
	/** Они же и соседние с ними: блок может встать и туда, и свет у края зависит от соседа. */
	private final LongOpenHashSet around = new LongOpenHashSet();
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
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					around.add(ChunkPos.asLong(x + dx, z + dz));
				}
			}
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
		around.clear();
	}

	LongSet columns() {
		return columns;
	}

	LongSet around() {
		return around;
	}

	/** Загружены ли все её чанки. */
	boolean loaded() {
		for (long column : around) {
			if (chunk(ChunkPos.getX(column), ChunkPos.getZ(column)) == null) {
				return false;
			}
		}
		return true;
	}

	/** Загружено ли всё: и её чанки, и те, кто в них лежит, и мир под ней. */
	boolean arrived() {
		for (long column : around) {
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
	protected void occupied(SectionPos at) {
		take(at.chunk().toLong());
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
		if (!embodied) {
			orders.body(id, true, frame().pose());
			orders.motion(id, (float) velocity.x, (float) velocity.y, (float) velocity.z, (float) spin.x, (float) spin.y, (float) spin.z);
			if (!live) {
				orders.hold(id, true);
			}
			embodied = true;
			saved = null;
		}
		super.tell(orders, book);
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
