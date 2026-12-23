package dev.dragonfly.entity;

import com.mojang.logging.LogUtils;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.construct.Trail;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.memory.ExpirableValue;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.entity.animal.turtle.Turtle;
import net.minecraft.world.entity.monster.creaking.Creaking;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelData;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Память о блоках, которые переехали. Житель помнит свою кровать и рабочее место, пчела — улей, игрок — где возродится, и всё — по
 * координатам. Корабль собрали, посадили или раскололи — они помнят то же самое на новом месте. Кого в этот миг не было, узнаёт
 * потом, по следу: {@link Trail}.
 */
public final class Recall {
	private static final Logger LOG = LogUtils.getLogger();

	private Recall() {
	}

	/** Из тех ли этот блок, которые помнят долго и ищут, вернувшись издалека. */
	public static boolean matters(BlockState state) {
		return PoiTypes.hasPoi(state) || state.getBlock() instanceof BedBlock || state.getBlock() instanceof RespawnAnchorBlock;
	}

	/**
	 * Блоки только что переехали: об этом узнают все, кто сейчас в мире.
	 *
	 * @param now где теперь клетка; {@code null} — она никуда не делась
	 */
	public static void moved(ServerLevel level, Function<BlockPos, @Nullable BlockPos> now) {
		for (Entity entity : level.getAllEntities()) {
			if (entity instanceof LivingEntity living) {
				recall(level, living, now);
			}
		}
		for (ServerPlayer player : level.getServer().getPlayerList().getPlayers()) {
			ServerPlayer.RespawnConfig home = player.getRespawnConfig();
			BlockPos bed = home == null || home.respawnData().dimension() != level.dimension() ? null : now.apply(home.respawnData().pos());
			if (bed != null) {
				rehome(player, home, bed);
			}
		}
	}

	/** Вернулся тот, кого не было: что за это время переехало, он помнит уже на новом месте. */
	public static void wake(ServerLevel level, Entity entity) {
		Trail trail = ServerConstructs.of(level).trail();
		if (!trail.isEmpty() && entity instanceof LivingEntity living && !(living instanceof Player)) {
			recall(level, living, pos -> {
				BlockPos now = trail.follow(pos);
				return now == pos || level.getPoiManager().getType(pos).isPresent() ? null : now;
			});
		}
	}

	private static void recall(ServerLevel level, LivingEntity living, Function<BlockPos, @Nullable BlockPos> now) {
		try {
			living.getSleepingPos().map(now).ifPresent(living::setSleepingPos);
			brain(level, living.getBrain(), now);
			if (living instanceof Mob mob && mob.hasHome()) {
				Optional.ofNullable(now.apply(mob.getHomePosition())).ifPresent(home -> mob.setHomeTo(home, mob.getHomeRadius()));
			}
			switch (living) {
				case Bee bee -> {
					Optional.ofNullable(bee.getHivePos()).map(now).ifPresent(bee::setHivePos);
					Optional.ofNullable(bee.getSavedFlowerPos()).map(now).ifPresent(bee::setSavedFlowerPos);
				}
				case Turtle turtle -> Optional.ofNullable(now.apply(turtle.homePos)).ifPresent(turtle::setHomePos);
				case Creaking creaking -> Optional.ofNullable(creaking.getHomePos()).map(now).ifPresent(creaking::setHomePos);
				default -> {
				}
			}
		} catch (RuntimeException failed) {
			// чужой моб с необычной памятью не должен помешать кораблю
			LOG.warn("{} не вспомнит, куда переехали блоки", living, failed);
		}
	}

	private static void brain(ServerLevel level, Brain<?> brain, Function<BlockPos, @Nullable BlockPos> now) {
		for (Map.Entry<MemoryModuleType<?>, Optional<? extends ExpirableValue<?>>> memory : brain.getMemories().entrySet()) {
			ExpirableValue<?> value = memory.getValue().orElse(null);
			Object there = value == null ? null : moved(level, value.getValue(), now);
			if (there != null) {
				memory.setValue(Optional.of(new ExpirableValue<>(there, value.getTimeToLive())));
			}
		}
	}

	/** То же воспоминание, но о новых местах; {@code null} — в нём ничего не переехало. */
	private static @Nullable Object moved(ServerLevel level, Object memory, Function<BlockPos, @Nullable BlockPos> now) {
		return switch (memory) {
			case BlockPos pos -> now.apply(pos);
			case GlobalPos at when at.dimension() == level.dimension() -> {
				BlockPos there = now.apply(at.pos());
				yield there == null ? null : GlobalPos.of(at.dimension(), there);
			}
			case Collection<?> all -> {
				boolean moved = false;
				Collection<Object> theirs = all instanceof Set ? new HashSet<>() : new ArrayList<>(all.size());
				for (Object one : all) {
					Object there = one instanceof BlockPos || one instanceof GlobalPos ? moved(level, one, now) : null;
					moved |= there != null;
					theirs.add(there == null ? one : there);
				}
				yield moved ? theirs : null;
			}
			default -> null;
		};
	}

	/** Сколько жителей числится за этим местом: за чужую кровать другой уже не ляжет. */
	public static int owners(ServerLevel level, BlockPos pos) {
		return place(level, pos).map(place -> place.getPoiType().value().maxTickets() - place.getFreeTickets()).orElse(0);
	}

	/** Место переехало вместе с теми, кто за ним числится, — и с теми, кого сейчас нет в мире. */
	public static void owned(ServerLevel level, BlockPos pos, int owners) {
		place(level, pos).ifPresent(place -> {
			for (int i = 0; i < owners; i++) {
				place.acquireTicket();
			}
			level.debugSynchronizers().updatePoi(pos);
		});
	}

	private static Optional<PoiRecord> place(ServerLevel level, BlockPos pos) {
		return level.getPoiManager().getInChunk(type -> true, new ChunkPos(pos), PoiManager.Occupancy.ANY).filter(place -> place.getPos().equals(pos)).findFirst();
	}

	// игроки

	private static void rehome(ServerPlayer player, ServerPlayer.RespawnConfig home, BlockPos bed) {
		LevelData.RespawnData was = home.respawnData();
		player.setRespawnPosition(new ServerPlayer.RespawnConfig(LevelData.RespawnData.of(was.dimension(), bed, was.yaw(), was.pitch()), home.forced()), false);
	}

	/** Игроку пора возродиться. Его кровать могла без него уехать на корабле или сойти на берег, а сам корабль — стоять незагруженным. */
	public static void home(ServerPlayer player) {
		ServerPlayer.RespawnConfig home = player.getRespawnConfig();
		ServerLevel level = home == null ? null : player.level().getServer().getLevel(home.respawnData().dimension());
		if (level == null) {
			return;
		}
		ServerConstructs constructs = ServerConstructs.of(level);
		BlockPos bed = home.respawnData().pos(), now = constructs.trail().follow(bed);
		constructs.fetch(bed);
		if (now != bed && !matters(level.getBlockState(bed))) {
			constructs.fetch(now);
			rehome(player, home, now);
		}
	}

	/** Где теперь магнетит, который был здесь; {@code null} — его больше нет. */
	public static @Nullable BlockPos lodestone(ServerLevel level, BlockPos was) {
		BlockPos now = ServerConstructs.of(level).trail().follow(was);
		return now != was && level.getPoiManager().existsAtPosition(PoiTypes.LODESTONE, now) ? now : null;
	}
}
