package dev.dragonfly.construct;

import io.netty.buffer.ByteBuf;
import it.unimi.dsi.fastutil.longs.LongIterable;
import it.unimi.dsi.fastutil.longs.LongIterator;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.phys.AABB;

/** Склеенная область: коробка клеток мира или двора, оба её угла входят. */
public record Patch(BlockPos low, BlockPos high) {
	/** Длиннее область не бывает, блоков. */
	public static final int LONGEST = 128;

	public static final StreamCodec<ByteBuf, Patch> STREAM_CODEC = StreamCodec.composite(BlockPos.STREAM_CODEC, Patch::low, BlockPos.STREAM_CODEC, Patch::high, Patch::of);

	/** По любым двум противоположным углам. */
	public static Patch of(BlockPos a, BlockPos b) {
		return new Patch(BlockPos.min(a, b), BlockPos.max(a, b));
	}

	/** Вокруг всех этих блоков; их хотя бы один. */
	public static Patch around(LongIterable blocks) {
		BlockPos low = BlockPos.of(blocks.iterator().nextLong()), high = low;
		for (LongIterator i = blocks.iterator(); i.hasNext(); ) {
			BlockPos block = BlockPos.of(i.nextLong());
			low = BlockPos.min(low, block);
			high = BlockPos.max(high, block);
		}
		return new Patch(low, high);
	}

	/** Сколько в ней блоков вдоль каждой оси. */
	public BlockPos size() {
		return new BlockPos(high.getX() - low.getX() + 1, high.getY() - low.getY() + 1, high.getZ() - low.getZ() + 1);
	}

	public int longest() {
		BlockPos size = size();
		return Math.max(size.getX(), Math.max(size.getY(), size.getZ()));
	}

	public long volume() {
		BlockPos size = size();
		return (long) size.getX() * size.getY() * size.getZ();
	}

	public boolean contains(BlockPos pos) {
		return contains(pos.getX(), pos.getY(), pos.getZ());
	}

	public boolean contains(int x, int y, int z) {
		return x >= low.getX() && x <= high.getX() && y >= low.getY() && y <= high.getY() && z >= low.getZ() && z <= high.getZ();
	}

	public boolean contains(Patch other) {
		return contains(other.low) && contains(other.high);
	}

	/** Одно ли они целое: пересекаются или стоят вплотную, грань к грани. Ребром и углом клей не держит. */
	public boolean joins(Patch other) {
		return (long) gap(low.getX(), high.getX(), other.low.getX(), other.high.getX()) + gap(low.getY(), high.getY(), other.low.getY(), other.high.getY())
				+ gap(low.getZ(), high.getZ(), other.low.getZ(), other.high.getZ()) <= 1;
	}

	/** Держит ли она этот блок: он внутри или стоит к ней вплотную. */
	public boolean joins(BlockPos block) {
		return joins(new Patch(block, block));
	}

	/** Сколько шагов между отрезками: 0 — пересекаются, 1 — стоят вплотную. */
	private static int gap(int low, int high, int from, int to) {
		return Math.max(0, Math.max(from - high, low - to));
	}

	/** Она же, но на новом месте. */
	Patch at(Placement place) {
		return of(place.of(low), place.of(high));
	}

	public AABB box() {
		return AABB.encapsulatingFullBlocks(low, high);
	}
}
