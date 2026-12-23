package dev.dragonfly.construct;

import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Quaterniond;

/** Сборка: блоки мира становятся конструкцией. Они уезжают во двор, а на их месте в тот же тик появляется тело. */
public final class Assembly {
	private Assembly() {
	}

	/** Блоки коробки, которым есть куда ехать: не воздух, не жидкость и не коренная порода. */
	public static LongOpenHashSet box(ServerLevel level, BlockPos a, BlockPos b) {
		LongOpenHashSet blocks = new LongOpenHashSet();
		for (BlockPos pos : BlockPos.betweenClosed(a, b)) {
			if (movable(level, pos)) {
				blocks.add(pos.asLong());
			}
		}
		return blocks;
	}

	private static boolean movable(ServerLevel level, BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		return !state.isAir() && !state.liquid() && state.getDestroySpeed(level, pos) >= 0;
	}

	/**
	 * Собирает конструкцию из этих блоков. Сначала загружаются её чанки во дворе, поэтому блоки уезжают через несколько тиков.
	 *
	 * @throws IllegalArgumentException блоков нет или они занимают слишком много места
	 */
	public static ServerConstruct assemble(ServerLevel level, LongOpenHashSet blocks) {
		if (blocks.isEmpty()) {
			throw new IllegalArgumentException("нечего собирать");
		}
		int lowX = Integer.MAX_VALUE, lowY = Integer.MAX_VALUE, lowZ = Integer.MAX_VALUE;
		int highX = Integer.MIN_VALUE, highY = Integer.MIN_VALUE, highZ = Integer.MIN_VALUE;
		for (LongIterator i = blocks.iterator(); i.hasNext(); ) {
			long pos = i.nextLong();
			lowX = Math.min(lowX, BlockPos.getX(pos));
			lowY = Math.min(lowY, BlockPos.getY(pos));
			lowZ = Math.min(lowZ, BlockPos.getZ(pos));
			highX = Math.max(highX, BlockPos.getX(pos));
			highY = Math.max(highY, BlockPos.getY(pos));
			highZ = Math.max(highZ, BlockPos.getZ(pos));
		}
		if (Math.max(highX - lowX, highZ - lowZ) > 2 * Yard.REACH) {
			throw new IllegalArgumentException("длиннее " + 2 * Yard.REACH + " блоков");
		}
		if (Yard.contains(highX)) {
			throw new IllegalArgumentException("это уже конструкция");
		}
		BlockPos anchor = new BlockPos(lowX + highX + 1 >> 1, lowY + highY + 1 >> 1, lowZ + highZ + 1 >> 1);
		Set<ChunkPos> columns = new LinkedHashSet<>();
		for (LongIterator i = blocks.iterator(); i.hasNext(); ) {
			long pos = i.nextLong();
			columns.add(new ChunkPos(BlockPos.getX(pos) - anchor.getX() >> 4, BlockPos.getZ(pos) - anchor.getZ() >> 4));
		}
		Frame frame = new Frame(anchor.getX(), anchor.getY(), anchor.getZ(), new Quaterniond());
		return ServerConstructs.of(level).create(frame, columns, construct -> {
			// пока грузились чанки, блоки могли сломать или залить
			LongOpenHashSet still = new LongOpenHashSet(blocks);
			still.removeIf(pos -> !movable(level, BlockPos.of(pos)));
			Relocation.move(level, still, construct.zero.subtract(anchor));
		});
	}
}
