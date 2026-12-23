package dev.dragonfly.construct;

import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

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
	 * Собирает конструкцию из этих блоков.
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
		Cargo cargo = new Cargo(level, blocks);
		if (cargo.isEmpty()) {
			throw new IllegalArgumentException("нечего собирать");
		}
		BlockPos anchor = new BlockPos(lowX + highX + 1 >> 1, lowY + highY + 1 >> 1, lowZ + highZ + 1 >> 1);
		ServerConstructs constructs = ServerConstructs.of(level);
		ServerConstruct construct = constructs.create(Frame.at(anchor.getX(), anchor.getY(), anchor.getZ()), cargo.columns(anchor));
		constructs.load(construct);
		cargo.put(construct.zero.subtract(anchor));
		constructs.tell(construct);
		// конструкция — всегда одно целое: что с остальным не связано, тут же станет отдельным
		constructs.orders().doubt(construct.id);
		return construct;
	}
}
