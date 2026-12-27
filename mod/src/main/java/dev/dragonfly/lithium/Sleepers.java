package dev.dragonfly.lithium;

import net.caffeinemc.mods.lithium.common.block.entity.SleepingBlockEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Воронки, которым нечего делать, Lithium усыпляет, а будит, когда рядом с ними что-то сменится. О корабле, который подошёл к причалу, он
 * не узнает, поэтому будим мы. Класс трогают, только когда Lithium есть.
 */
public final class Sleepers {
	/** Раз в столько тиков проверяем, не подошёл ли кто: за это время воронка сделала бы один ход. */
	public static final int EVERY = 8;

	/** Воронка, которая ждёт кого-то со стороны: сундука над собой или перед собой у неё нет. */
	public interface Waiting {
		boolean dragonfly$waits();
	}

	private Sleepers() {
	}

	/** Будит в этой коробке мира тех, кому корабль может быть нужен. */
	public static void rouse(ServerLevel level, AABB around) {
		for (int x = Mth.floor(around.minX) >> 4; x <= Mth.floor(around.maxX) >> 4; x++) {
			for (int z = Mth.floor(around.minZ) >> 4; z <= Mth.floor(around.maxZ) >> 4; z++) {
				LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
				if (chunk == null) {
					continue;
				}
				for (BlockEntity one : chunk.getBlockEntities().values()) {
					if (one instanceof Waiting hopper && one instanceof SleepingBlockEntity sleeper && sleeper.isSleeping()
							&& around.contains(Vec3.atCenterOf(one.getBlockPos())) && hopper.dragonfly$waits()) {
						sleeper.wakeUpNow();
					}
				}
			}
		}
	}
}
