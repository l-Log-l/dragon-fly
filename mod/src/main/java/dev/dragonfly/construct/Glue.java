package dev.dragonfly.construct;

import com.mojang.serialization.Codec;
import dev.dragonfly.api.ConstructEvents;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.longs.LongList;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.stream.LongStream;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

/**
 * Клей измерения: какие области склеены. Сам он ничего не держит — это разметка, по которой {@code стапель} собирает корабль. Блоки
 * области уезжают — уезжает и она, а где они остались, там остаётся.
 */
public final class Glue {
	/** Больше областей в измерении не бывает. */
	public static final int MOST = 4096;
	/** На столько коробка чужого клея может не доставать до границ клеток, блоков. */
	private static final double SKIN = 0.01;

	/** По два числа на область: нижний и верхний угол. */
	static final Codec<Glue> CODEC = Codec.LONG_STREAM.xmap(Glue::new,
			glue -> glue.patches.stream().flatMapToLong(patch -> LongStream.of(patch.low().asLong(), patch.high().asLong())));

	private final List<Patch> patches = new ArrayList<>();
	/** Растёт с каждой переменой. */
	private int version;

	Glue() {
	}

	private Glue(LongStream corners) {
		long[] all = corners.limit(2 * MOST).toArray();
		for (int i = 1; i < all.length; i += 2) {
			patches.add(Patch.of(BlockPos.of(all[i - 1]), BlockPos.of(all[i])));
		}
	}

	public List<Patch> all() {
		return Collections.unmodifiableList(patches);
	}

	public int version() {
		return version;
	}

	/** @return {@code false} — такая уже есть или в измерении их и так слишком много */
	boolean add(Patch patch) {
		if (patches.size() >= MOST || patches.contains(patch)) {
			return false;
		}
		patches.add(patch);
		version++;
		return true;
	}

	boolean remove(Patch patch) {
		boolean known = patches.remove(patch);
		version += known ? 1 : 0;
		return known;
	}

	/** Области, которые вместе с этой клеткой составляют одно целое: её собственные, соседние с ней, соседние с ними. */
	public static List<Patch> around(Collection<Patch> all, BlockPos pos) {
		List<Patch> left = new ArrayList<>(all), held = new ArrayList<>();
		held.add(new Patch(pos, pos)); // от неё и расходится
		for (int i = 0; i < held.size() && !left.isEmpty(); i++) {
			Patch here = held.get(i);
			left.removeIf(patch -> here.joins(patch) && held.add(patch));
		}
		return held.subList(1, held.size());
	}

	/** То же вместе с клеем других модов. Тот держит лишь то, что внутри одной его области: рядом с ней — уже не склеено. */
	public static List<Patch> around(Level level, Collection<Patch> all, BlockPos pos) {
		List<Patch> left = new ArrayList<>(all), held = new ArrayList<>();
		held.add(new Patch(pos, pos));
		for (int i = 0; i < held.size() && held.size() <= MOST; i++) {
			Patch here = held.get(i);
			left.removeIf(patch -> here.joins(patch) && held.add(patch));
			ConstructEvents.GLUED.invoker().glued(level, here.box(), box -> {
				Patch patch = Patch.of(BlockPos.containing(box.minX + SKIN, box.minY + SKIN, box.minZ + SKIN), BlockPos.containing(box.maxX - SKIN, box.maxY - SKIN, box.maxZ - SKIN));
				if (patch.box().intersects(here.box()) && !held.contains(patch)) {
					held.add(patch);
				}
			});
		}
		return held.subList(1, held.size());
	}

	// переезд

	/**
	 * Блоки переехали, и на прежнем месте их уже нет. Область, где больше ничего не осталось, едет следом целиком, а с ней и пустые
	 * рядом: их обвели для того, что ещё построят. Где осталось — та стоит, а переехавшие получают свою.
	 */
	void moved(Level level, LongList blocks, Placement there) {
		if (patches.isEmpty() || blocks.isEmpty()) {
			return;
		}
		BlockPos first = BlockPos.of(blocks.getLong(0));
		if (Yard.contains(first) && !Yard.contains(there.of(first))) {
			// корабля больше нет: на берег сходят все его области, и пустые тоже
			int plot = Yard.plot(first.getX(), first.getZ());
			patches.replaceAll(patch -> plot(patch) == plot ? patch.at(there) : patch);
			version++;
			return;
		}
		Patch space = bounds(blocks, null);
		List<Patch> went = new ArrayList<>(), parts = new ArrayList<>();
		for (Patch patch : patches) {
			if (!patch.joins(space)) {
				continue;
			}
			Patch part = bounds(blocks, patch);
			if (Selection.any(level, patch)) {
				if (part != null) {
					parts.add(part);
				}
			} else if (part != null || blocks.longStream().anyMatch(block -> patch.joins(BlockPos.of(block)))) {
				went.add(patch);
			}
		}
		patches.removeAll(went);
		parts.forEach(patch -> come(patch.at(there)));
		for (int i = 0; i < went.size(); i++) {
			Patch gone = went.get(i);
			patches.removeIf(patch -> gone.joins(patch) && !Selection.any(level, patch) && went.add(patch));
		}
		went.forEach(patch -> come(patch.at(there)));
	}

	/** На новом месте появляется область, если там не склеено и без неё. */
	private void come(Patch patch) {
		version++;
		if (patches.size() < MOST && patches.stream().noneMatch(known -> known.contains(patch))) {
			patches.add(patch);
		}
	}

	/** Коробка тех блоков, что лежат в этой области; {@code within = null} — всех; {@code null} — таких нет. */
	private static @Nullable Patch bounds(LongList blocks, @Nullable Patch within) {
		int lowX = Integer.MAX_VALUE, lowY = Integer.MAX_VALUE, lowZ = Integer.MAX_VALUE;
		int highX = Integer.MIN_VALUE, highY = Integer.MIN_VALUE, highZ = Integer.MIN_VALUE;
		for (int i = 0; i < blocks.size(); i++) {
			long pos = blocks.getLong(i);
			int x = BlockPos.getX(pos), y = BlockPos.getY(pos), z = BlockPos.getZ(pos);
			if (within == null || within.contains(x, y, z)) {
				lowX = Math.min(lowX, x);
				lowY = Math.min(lowY, y);
				lowZ = Math.min(lowZ, z);
				highX = Math.max(highX, x);
				highY = Math.max(highY, y);
				highZ = Math.max(highZ, z);
			}
		}
		return lowX > highX ? null : new Patch(new BlockPos(lowX, lowY, lowZ), new BlockPos(highX, highY, highZ));
	}

	private static int plot(Patch patch) {
		return Yard.contains(patch.low()) ? Yard.plot(patch.low().getX(), patch.low().getZ()) : -1;
	}

	/** Этой конструкции больше нет, и клеить на её месте нечего. */
	void forget(int plot) {
		version += patches.removeIf(patch -> plot(patch) == plot) ? 1 : 0;
	}
}
