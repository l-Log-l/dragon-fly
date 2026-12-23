package dev.dragonfly.construct;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.dragonfly.engine.protocol.Pose;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import net.minecraft.core.UUIDUtil;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Что о конструкциях измерения записано на диск. Их блоки сохраняет сама игра — в чанках двора. */
final class Ledger extends SavedData {
	static final Codec<Pose> POSE = RecordCodecBuilder.create(i -> i.group(
			Codec.LONG_STREAM.fieldOf("at").forGetter(p -> LongStream.of(p.x(), p.y(), p.z())),
			Codec.INT_STREAM.fieldOf("turn").forGetter(p -> IntStream.of(p.turnX(), p.turnY(), p.turnZ(), p.turnW()))
	).apply(i, (at, turn) -> {
		long[] a = at.toArray();
		int[] t = turn.toArray();
		return a.length == 3 && t.length == 4 ? new Pose(a[0], a[1], a[2], t[0], t[1], t[2], t[3]) : Pose.ZERO;
	}));

	private static final Codec<AABB> BOX = RecordCodecBuilder.create(i -> i.group(
			Vec3.CODEC.fieldOf("low").forGetter(AABB::getMinPosition),
			Vec3.CODEC.fieldOf("high").forGetter(AABB::getMaxPosition)
	).apply(i, AABB::new));

	/**
	 * Одна конструкция.
	 *
	 * @param box     коробка её блоков, от нуля
	 * @param columns чанки двора с её блоками
	 */
	record Entry(UUID uuid, int plot, Pose pose, Vec3 velocity, Vec3 spin, AABB box, List<Long> columns) {
		static final Codec<Entry> CODEC = RecordCodecBuilder.create(i -> i.group(
				UUIDUtil.CODEC.fieldOf("uuid").forGetter(Entry::uuid),
				Codec.INT.fieldOf("plot").forGetter(Entry::plot),
				POSE.fieldOf("pose").forGetter(Entry::pose),
				Vec3.CODEC.optionalFieldOf("velocity", Vec3.ZERO).forGetter(Entry::velocity),
				Vec3.CODEC.optionalFieldOf("spin", Vec3.ZERO).forGetter(Entry::spin),
				BOX.fieldOf("box").forGetter(Entry::box),
				Codec.LONG.listOf().fieldOf("columns").forGetter(Entry::columns)
		).apply(i, Entry::new));

		/** Задевает ли её эта коробка мира. */
		boolean touches(AABB space) {
			return Frame.of(pose).in(space).intersects(box);
		}

		Shadow shadow() {
			return new Shadow(Frame.of(pose), box);
		}
	}

	/**
	 * Место двора, с которого конструкция исчезла, а файлы ещё лежат.
	 *
	 * @param columns чанки, которые она занимала
	 */
	record Ruin(int plot, List<Long> columns) {
		static final Codec<Ruin> CODEC = RecordCodecBuilder.create(i -> i.group(
				Codec.INT.fieldOf("plot").forGetter(Ruin::plot),
				Codec.LONG.listOf().fieldOf("columns").forGetter(Ruin::columns)
		).apply(i, Ruin::new));
	}

	private static final Codec<Ledger> CODEC = RecordCodecBuilder.create(i -> i.group(
			Entry.CODEC.listOf().fieldOf("constructs").forGetter(Ledger::everything),
			Codec.INT.optionalFieldOf("next_plot", 0).forGetter(l -> l.next),
			Ruin.CODEC.listOf().optionalFieldOf("ruins", List.of()).forGetter(l -> List.copyOf(l.ruins.values()))
	).apply(i, Ledger::new));

	static final SavedDataType<Ledger> TYPE = new SavedDataType<>("dragonfly_constructs", Ledger::new, CODEC, null);

	/** Те, что сейчас не загружены. */
	final Map<UUID, Entry> resting = new LinkedHashMap<>();
	/** Места двора, которые пора подмести. */
	final Map<Integer, Ruin> ruins = new LinkedHashMap<>();
	/** Те, что загружены, — какими они стали к этой минуте. */
	Supplier<List<Entry>> living = List::of;
	/** Место двора, с которого искать свободное. */
	int next;

	private Ledger() {
	}

	private Ledger(List<Entry> entries, int next, List<Ruin> ruins) {
		entries.forEach(entry -> resting.put(entry.uuid, entry));
		ruins.forEach(ruin -> this.ruins.put(ruin.plot, ruin));
		this.next = next;
	}

	private List<Entry> everything() {
		List<Entry> all = new ArrayList<>(resting.values());
		all.addAll(living.get());
		return all;
	}
}
