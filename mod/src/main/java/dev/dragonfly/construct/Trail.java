package dev.dragonfly.construct;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongList;
import java.util.List;
import java.util.stream.LongStream;
import net.minecraft.core.BlockPos;
import org.jspecify.annotations.Nullable;

/**
 * Адреса переехавших кроватей, ульев и магнетитов. Кто помнит их по координатам, а в миг переезда был далеко — вышел из игры или остался
 * в незагруженном чанке, — узнает новый адрес, когда вернётся.
 */
public final class Trail {
	/** Столько последних переездов помнится. */
	private static final int MOST = 10_000;
	/** Больше переездов подряд бывает только в испорченной записи. */
	private static final int HOPS = 1000;

	/** Конструкция стала блоками мира или рассыпалась. */
	private record Ashore(int plot, Placement place) {
		static final Codec<Ashore> CODEC = RecordCodecBuilder.create(i -> i.group(
				Codec.INT.fieldOf("plot").forGetter(Ashore::plot),
				Placement.CODEC.fieldOf("place").forGetter(Ashore::place)
		).apply(i, Ashore::new));
	}

	static final Codec<Trail> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.LONG_STREAM.fieldOf("moved").forGetter(trail -> trail.moved.long2LongEntrySet().stream().flatMapToLong(one -> LongStream.of(one.getLongKey(), one.getLongValue()))),
			Ashore.CODEC.listOf().fieldOf("ashore").forGetter(trail -> trail.ashore.int2ObjectEntrySet().stream().map(one -> new Ashore(one.getIntKey(), one.getValue())).toList())
	).apply(i, Trail::new));

	/** Откуда и куда уехал блок. Там, где он стоит сейчас, дальнейшего адреса нет, поэтому по кругу эти адреса не ведут. */
	private final Long2LongLinkedOpenHashMap moved = new Long2LongLinkedOpenHashMap();
	/** Где теперь место двора, с которого конструкция исчезла: сразу все его клетки. */
	private final Int2ObjectLinkedOpenHashMap<Placement> ashore = new Int2ObjectLinkedOpenHashMap<>();

	Trail() {
	}

	private Trail(LongStream moved, List<Ashore> ashore) {
		long[] cells = moved.toArray();
		for (int i = 1; i < cells.length; i += 2) {
			this.moved.put(cells[i - 1], cells[i]);
		}
		ashore.forEach(one -> this.ashore.put(one.plot, one.place));
	}

	/** Эти блоки переехали. */
	void moved(LongList blocks, Placement there) {
		for (long from : blocks) {
			long to = there.of(from);
			moved.remove(to);
			if (Yard.contains(BlockPos.getX(to))) {
				moved.putAndMoveToLast(from, to);
			}
		}
		while (moved.size() > MOST) {
			moved.removeFirstLong();
		}
	}

	/** Конструкции на этом месте двора больше нет, а стояла она так. */
	void ashore(int plot, Placement there) {
		ashore.putAndMoveToLast(plot, there);
		while (ashore.size() > MOST) {
			ashore.removeFirst();
		}
	}

	/** Место двора занимает новая конструкция. */
	void vacate(int plot) {
		ashore.remove(plot);
	}

	/** Где теперь место двора, с которого конструкция исчезла; {@code null} — она ещё там или о ней уже забыли. */
	@Nullable Placement ashore(int plot) {
		return ashore.get(plot);
	}

	public boolean isEmpty() {
		return moved.isEmpty() && ashore.isEmpty();
	}

	/** Где теперь блок, который когда-то стоял здесь. Не переезжал — здесь же. */
	public BlockPos follow(BlockPos pos) {
		long was = pos.asLong(), now = was;
		for (int i = 0; i < HOPS; i++) {
			Placement place = Yard.contains(BlockPos.getX(now)) ? ashore.get(Yard.plot(BlockPos.getX(now), BlockPos.getZ(now))) : null;
			long next = place != null ? place.of(now) : moved.getOrDefault(now, now);
			if (next == now) {
				break;
			}
			now = next;
		}
		return now == was ? pos : BlockPos.of(now);
	}
}
