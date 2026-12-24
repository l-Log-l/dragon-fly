package dev.dragonfly.construct;

import dev.dragonfly.Rules;
import dev.dragonfly.yard.Yard;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Безбилетники: мобы, которые заводятся на корабле сами, как в любом доме. Кто, где и сколько — решает сама игра. Клетки двора для неё
 * обычные: свет в них настоящий, биом — тот, над которым корабль, а расстояния до игроков меряются по миру. Найти место среди блоков
 * мира она бы не смогла: выше земли она не ищет, а корабль в мире — пустота.
 */
public final class Stowaways {
	/** Дальше от игрока никто не заводится, блоков. */
	private static final double FAR = NaturalSpawner.SPAWN_DISTANCE_BLOCK;

	private Stowaways() {
	}

	/** Раз в тик, перед чанками мира. */
	public static void board(ServerLevel level, NaturalSpawner.SpawnState state, List<MobCategory> categories) {
		if (categories.isEmpty() || !level.getGameRules().get(Rules.MOBS_ABOARD)) {
			return;
		}
		for (ServerConstruct ship : ServerConstructs.of(level).all()) {
			if (ship.embodied() && !ship.frozen() && ship.wave == null && inhabited(level, ship)) {
				board(level, ship, state, categories);
			}
		}
	}

	/** Один заход на этот корабль, без вопроса, есть ли кто рядом. */
	public static void board(ServerLevel level, ServerConstruct ship, NaturalSpawner.SpawnState state, List<MobCategory> categories) {
		for (long column : ship.columns()) {
			LevelChunk chunk = level.getChunkSource().getChunkNow(ChunkPos.getX(column), ChunkPos.getZ(column));
			if (chunk != null) {
				NaturalSpawner.spawnForChunk(level, chunk, state, categories);
			}
		}
	}

	private static boolean inhabited(ServerLevel level, ServerConstruct ship) {
		for (ServerPlayer player : level.players()) {
			if (!player.isSpectator() && ship.bounds().distanceToSqr(player.position()) < Mth.square(FAR)) {
				return true;
			}
		}
		return false;
	}

	/** Чанк мира, где сейчас корабль с этим чанком двора: по нему игра считает, сколько мобов рядом с игроком уже есть. */
	public static ChunkPos over(ServerLevel level, ChunkPos chunk) {
		ServerConstruct ship = Yard.containsChunk(chunk.x) ? ServerConstructs.of(level).onPlot(Yard.plotOfChunk(chunk.x, chunk.z)) : null;
		return ship == null ? chunk : new ChunkPos(BlockPos.containing(ship.bounds().getCenter()));
	}
}
