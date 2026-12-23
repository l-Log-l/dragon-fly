package dev.dragonfly.entity;

import dev.dragonfly.construct.Frame;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.mixin.LevelAccessor;
import dev.dragonfly.yard.Yard;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.entity.ChunkEntities;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Команда корабля: все, кто на нём, кроме игроков. На диске они лежат вместе с ним, в его чанках двора, и там же, где стояли на палубе.
 * Поэтому загрузиться раньше корабля и провалиться сквозь него они не могут, а он — уйти без них.
 *
 * <p>Двор для них — каюта: корабль ещё не здесь или под ними не загружен мир, и они стоят там, где лежат, и ничего не делают.
 */
public final class Crew {
	/** Стоявший на палубе после пересчёта не должен оказаться в самой палубе, блоков. */
	private static final double LIFT = 1 / 1024.0;

	private Crew() {
	}

	/** Корабль, с которым оно едет, если тот сейчас в мире. */
	private static @Nullable ServerConstruct ship(Entity entity) {
		return Ride.host(entity) instanceof ServerConstruct ship && ship.embodied() ? ship : null;
	}

	/** Записывать ли его вместе с кораблём. Игрока и лодку под ним пишет сама игра, в файл игрока. */
	private static boolean belongs(Entity entity) {
		return entity.shouldBeSaved() && entity.getType().canSerialize();
	}

	/** Есть ли у корабля чанк, где оно встало бы в каюту. Тот, кто подпрыгнул далеко за бортом, остаётся в мире. */
	private static boolean fits(Entity entity, ServerConstruct ship) {
		Vec3 at = ship.toYard(entity.position());
		return ship.columns().contains(ChunkPos.asLong(Mth.floor(at.x) >> 4, Mth.floor(at.z) >> 4));
	}

	/** Живёт ли оно, даже если мир под ним уже замер: корабль ещё живёт, весь целиком. */
	public static boolean sails(Entity entity) {
		ServerConstruct ship = ship(entity);
		return ship != null && ship.live();
	}

	/** Стоит ли оно пока в каюте. */
	public static boolean waits(Entity entity) {
		if (!Yard.contains(entity.getX()) || !(entity.level() instanceof ServerLevel level) || entity instanceof ServerPlayer || Walking.stays(entity)) {
			return false;
		}
		ServerConstruct ship = ServerConstructs.at(level, entity.blockPosition());
		return ship == null || !ship.embodied() || !loaded(level, ship.toWorld(entity.position()));
	}

	private static boolean loaded(ServerLevel level, Vec3 at) {
		return level.areEntitiesLoaded(ChunkPos.asLong(Mth.floor(at.x) >> 4, Mth.floor(at.z) >> 4));
	}

	private static Frame cabin(ServerConstruct ship) {
		return Frame.at(ship.zero.getX(), ship.zero.getY(), ship.zero.getZ());
	}

	/** Корабль здесь: из кают выходят все, у кого внизу загружен мир. */
	public static void disembark(ServerLevel level, ServerConstruct ship) {
		List<Entity> waiting = new ArrayList<>();
		((LevelAccessor) level).dragonfly$entities().get(ship.box().inflate(8).move(ship.zero), entity -> {
			if (!Walking.stays(entity) && !entity.isPassenger() && !(entity instanceof ServerPlayer) && loaded(level, ship.toWorld(entity.position()))) {
				waiting.add(entity);
			}
		});
		for (Entity entity : waiting) {
			Ride.shift(entity, cabin(ship), ship.frame());
			entity.setPos(entity.getX(), entity.getY() + LIFT, entity.getZ());
			entity.setOldPosAndRot();
			ServerConstructs.of(level).walking().board(entity, ship);
		}
	}

	/** Корабль уходит на диск: команда расходится по каютам, а оттуда её запишет сама игра. */
	public static void embark(ServerLevel level, ServerConstruct ship) {
		for (Entity entity : List.copyOf(ServerConstructs.of(level).walking().riders())) {
			if (!entity.isPassenger() && ship(entity) == ship && belongs(entity)) {
				if (fits(entity, ship)) {
					stow(level, entity, ship);
				} else {
					ServerConstructs.of(level).walking().leave(entity);
				}
			}
		}
	}

	private static void stow(ServerLevel level, Entity entity, ServerConstruct ship) {
		Ride.shift(entity, ship.frame(), cabin(ship));
		ServerConstructs.of(level).walking().leave(entity);
	}

	/** Чанк мира уходит на диск, а кто-то в нём едет на корабле, который остаётся. */
	public static void remain(ServerLevel level, long chunk) {
		for (Entity entity : List.copyOf(ServerConstructs.of(level).walking().riders())) {
			ServerConstruct ship = entity.chunkPosition().toLong() == chunk && !entity.isPassenger() ? ship(entity) : null;
			if (ship != null && belongs(entity) && fits(entity, ship)) {
				stow(level, entity, ship);
			}
		}
	}

	/** Игра пишет существ чанка на диск. Команда пишется не с миром, который сейчас под кораблём, а с самим кораблём. */
	public static void store(ServerLevel level, ChunkEntities<Entity> chunk, Consumer<ChunkEntities<Entity>> write) {
		ServerConstructs constructs = ServerConstructs.of(level);
		if (constructs.walking().riders().isEmpty()) {
			write.accept(chunk);
			return;
		}
		ChunkPos pos = chunk.getPos();
		if (!Yard.containsChunk(pos.x)) {
			List<Entity> ashore = chunk.getEntities().filter(entity -> {
				ServerConstruct ship = ship(entity);
				return ship == null || !belongs(entity) || !fits(entity, ship);
			}).toList();
			write.accept(new ChunkEntities<>(pos, ashore));
			return;
		}
		ServerConstruct ship = constructs.onPlot(Yard.plotOfChunk(pos.x, pos.z));
		List<Entity> all = new ArrayList<>(chunk.getEntities().toList());
		List<Stance> places = new ArrayList<>();
		for (Entity entity : constructs.walking().riders()) {
			if (ship != null && !entity.isPassenger() && ship(entity) == ship && belongs(entity)) {
				Vec3 at = ship.toYard(entity.position());
				if (Mth.floor(at.x) >> 4 == pos.x && Mth.floor(at.z) >> 4 == pos.z) {
					all.add(entity);
					entity.getSelfAndPassengers().forEach(one -> {
						places.add(new Stance(one));
						recast(one, ship.frame(), cabin(ship));
					});
				}
			}
		}
		try {
			write.accept(new ChunkEntities<>(pos, all));
		} finally {
			places.forEach(Stance::restore);
		}
	}

	/** На миг, пока его записывают, ставит существо в каюту. Игра об этом не узнаёт: меняются только поля, которые вернёт {@link Stance}. */
	private static void recast(Entity entity, Frame from, Frame to) {
		entity.position = Ride.moved(entity.position, from, to);
		if (entity instanceof Projectile) {
			Ride.point(entity, from, to);
		} else {
			float turn = from.yawTo(to);
			Stance.turn(entity, turn, 0);
			entity.deltaMovement = entity.deltaMovement.yRot(-turn * Mth.DEG_TO_RAD);
		}
	}
}
