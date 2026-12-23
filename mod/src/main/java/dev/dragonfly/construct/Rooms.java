package dev.dragonfly.construct;

import dev.dragonfly.block.Fluids;
import dev.dragonfly.engine.EngineWorld;
import dev.dragonfly.engine.protocol.Pose;
import dev.dragonfly.engine.protocol.RoomView;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Корпус конструкции изнутри: какие клетки закрыты от воды вокруг, на какие отсеки они делятся и сколько в каждый натекло. Всё это
 * находит движок — на этих же отсеках конструкция и плавает, — а игрок узнаёт от сервера. Стенка сдвинулась — корпус уже другой, и
 * здесь будет другой объект; меняется в нём только налитое.
 */
public final class Rooms {
	/** Снаружи: там то же, что и вокруг. */
	public static final int OUT = -2;
	/** Блок, который воду не пускает: целый или дверь. */
	public static final int WALL = -1;
	/** Клеток в секции; порядок в ней — как у самой игры: y, z, x. */
	public static final int CELLS = 4096;
	/** Число, которым записана клетка, больше её места на столько: ноль — снаружи. */
	private static final int SHIFT = 2;
	/** Отсеков с бо́льшим номером не различаем: просто сухо. */
	private static final int MOST = Character.MAX_VALUE - SHIFT;

	public static final Rooms NONE = new Rooms(Long2ObjectMaps.emptyMap());

	/**
	 * Отсек.
	 *
	 * @param cell   одна из его клеток, от нуля конструкции
	 * @param middle середина их всех
	 * @param volume сколько их
	 * @param box    в какую коробку они помещаются
	 */
	public record Room(BlockPos cell, Vec3 middle, int volume, BoundingBox box) {
	}

	/**
	 * Жидкость в отсеке.
	 *
	 * @param water сколько её, блоков
	 * @param level её поверхность над серединой отсека, блоков по вертикали мира
	 */
	public record Fill(int room, Fluid fluid, float water, float level) {
	}

	/** Что делать с клеткой отсека. */
	interface Visitor {
		void visit(BlockPos.MutableBlockPos cell, int room);
	}

	private final Long2ObjectMap<char[]> cells;
	private final @Nullable Room[] rooms;
	private final BitSet leaky = new BitSet();
	private @Nullable Fill[] fills;
	private boolean wet;

	/** @param cells секции от нуля конструкции, в клетках — место плюс два */
	public Rooms(Long2ObjectMap<char[]> cells) {
		this.cells = cells;
		int count = 0;
		for (char[] section : cells.values()) {
			for (char what : section) {
				count = Math.max(count, what - SHIFT + 1);
			}
		}
		count = Math.min(count, MOST);
		BlockPos[] first = new BlockPos[count];
		BlockPos.MutableBlockPos[] low = new BlockPos.MutableBlockPos[count], high = new BlockPos.MutableBlockPos[count];
		long[] x = new long[count], y = new long[count], z = new long[count];
		int[] volume = new int[count];
		each((cell, room) -> {
			if (volume[room]++ == 0) {
				first[room] = cell.immutable();
				low[room] = cell.mutable();
				high[room] = cell.mutable();
			}
			low[room].set(Math.min(low[room].getX(), cell.getX()), Math.min(low[room].getY(), cell.getY()), Math.min(low[room].getZ(), cell.getZ()));
			high[room].set(Math.max(high[room].getX(), cell.getX()), Math.max(high[room].getY(), cell.getY()), Math.max(high[room].getZ(), cell.getZ()));
			x[room] += cell.getX();
			y[room] += cell.getY();
			z[room] += cell.getZ();
		});
		rooms = new Room[count];
		for (int i = 0; i < count; i++) {
			if (volume[i] > 0) {
				double all = volume[i];
				rooms[i] = new Room(first[i], new Vec3(x[i] / all + 0.5, y[i] / all + 0.5, z[i] / all + 0.5), volume[i], BoundingBox.fromCorners(low[i], high[i]));
			}
		}
		fills = new Fill[count];
	}

	/** Спрашивает движок. Поза конструкции должна быть той же, что у него. */
	static Rooms ask(EngineWorld engine, Construct construct) {
		engine.questions().rooms(construct.id, true);
		ByteBuffer answer = engine.ask();
		RoomView[] views = new RoomView[answer.getInt()];
		for (int i = 0; i < views.length; i++) {
			views[i] = new RoomView();
			views[i].read(answer);
		}
		Long2ObjectOpenHashMap<char[]> cells = new Long2ObjectOpenHashMap<>();
		for (int sections = answer.getInt(); sections > 0; sections--) {
			char[] section = new char[CELLS];
			cells.put(SectionPos.asLong(answer.getInt(), answer.getInt(), answer.getInt()), section);
			for (int rows = answer.getInt(); rows > 0; rows--) {
				int row = answer.get() & 255, bits = answer.getShort() & 0xffff;
				char what = (char) (Math.min(answer.getInt(), MOST) + SHIFT);
				for (; bits != 0; bits &= bits - 1) {
					section[row << 4 | Integer.numberOfTrailingZeros(bits)] = what;
				}
			}
		}
		Rooms rooms = new Rooms(cells);
		for (int i = 0; i < Math.min(views.length, rooms.rooms.length); i++) {
			rooms.leaky.set(i, views[i].leaky);
			if (views[i].water > 0) {
				rooms.fill(construct.frame(), i, views[i].kind, views[i].water, views[i].surface);
			}
		}
		return rooms;
	}

	// клетки

	/** Что в этой клетке, считая от нуля конструкции: {@link #OUT}, {@link #WALL} или номер отсека. */
	public int at(int x, int y, int z) {
		return what(cells.get(SectionPos.asLong(x >> 4, y >> 4, z >> 4)), (y & 15) << 8 | (z & 15) << 4 | x & 15);
	}

	/** Клетки по секциям от нуля конструкции. Менять их нельзя: они общие. */
	public Long2ObjectMap<char[]> cells() {
		return cells;
	}

	/** Что в этой клетке такой секции: {@link #OUT}, {@link #WALL} или номер отсека. */
	public static int what(char @Nullable [] section, int cell) {
		return section == null ? OUT : section[cell] - SHIFT;
	}

	/** Перебирает клетки отсеков, от нуля конструкции. */
	void each(Visitor visitor) {
		BlockPos.MutableBlockPos cell = new BlockPos.MutableBlockPos();
		for (Long2ObjectMap.Entry<char[]> entry : Long2ObjectMaps.fastIterable(cells)) {
			int x = SectionPos.x(entry.getLongKey()) << 4, y = SectionPos.y(entry.getLongKey()) << 4, z = SectionPos.z(entry.getLongKey()) << 4;
			char[] section = entry.getValue();
			for (int i = 0; i < CELLS; i++) {
				int room = section[i] - SHIFT;
				if (room >= 0 && room < MOST) {
					visitor.visit(cell.set(x + (i & 15), y + (i >> 8), z + (i >> 4 & 15)), room);
				}
			}
		}
	}

	/** Секции, которые здесь не такие, как у прежнего корпуса. */
	LongSet unlike(Rooms before) {
		LongOpenHashSet other = new LongOpenHashSet();
		cells.forEach((at, section) -> {
			if (!Arrays.equals(section, before.cells.get(at))) {
				other.add(at);
			}
		});
		before.cells.keySet().forEach(at -> {
			if (!cells.containsKey(at)) {
				other.add(at);
			}
		});
		return other;
	}

	// отсеки

	/** Сколько отсеков. */
	public int count() {
		return rooms.length;
	}

	/** {@code null} — такого отсека нет. */
	public @Nullable Room room(int room) {
		return room >= 0 && room < rooms.length ? rooms[room] : null;
	}

	/** Держится ли сухим только потому, что вода ещё не дошла: стена пробита. Знает это лишь сервер. */
	public boolean leaky(int room) {
		return leaky.get(room);
	}

	/** О каких отсеках надо помнить, пока конструкции нет: где есть жидкость и где её пока нет лишь потому, что она не успела натечь. */
	List<Ledger.Hold> holds() {
		List<Ledger.Hold> holds = new ArrayList<>();
		for (int i = 0; i < rooms.length; i++) {
			Fill fill = fills[i];
			if (rooms[i] != null && (fill != null || leaky(i))) {
				holds.add(new Ledger.Hold(rooms[i].cell, fill == null ? Fluids.of(0) : fill.fluid, fill == null ? 0 : fill.water, leaky(i) ? parts(i) : List.of()));
			}
		}
		return holds;
	}

	private List<Ledger.Part> parts(int room) {
		List<Ledger.Part> parts = new ArrayList<>();
		cells.forEach((at, section) -> {
			long[] its = new long[CELLS / Long.SIZE];
			boolean any = false;
			for (int i = 0; i < CELLS; i++) {
				if (section[i] - SHIFT == room) {
					its[i >> 6] |= 1L << i;
					any = true;
				}
			}
			if (any) {
				parts.add(new Ledger.Part(new BlockPos(SectionPos.x(at), SectionPos.y(at), SectionPos.z(at)), its));
			}
		});
		return parts;
	}

	// налитое

	/** Жидкость в отсеке; {@code null} — сухо или это не отсек. */
	public @Nullable Fill fill(int room) {
		return room >= 0 && room < fills.length ? fills[room] : null;
	}

	public List<Fill> fills() {
		return wet ? Arrays.stream(fills).filter(Objects::nonNull).toList() : List.of();
	}

	/** Есть ли жидкость хоть в одном. */
	public boolean wet() {
		return wet;
	}

	/** Теперь налито столько. О каком отсеке не сказано, тот сух. */
	public void fill(List<Fill> now) {
		fills = new Fill[rooms.length];
		wet = false;
		now.forEach(this::set);
	}

	/** @param surface высота поверхности в мире, числом движка */
	void fill(Frame frame, int room, int kind, float water, long surface) {
		Room its = room(room);
		if (its != null) {
			set(new Fill(room, Fluids.of(kind), water, (float) (Pose.blocks(surface) - frame.out(its.middle.x, its.middle.y, its.middle.z).y)));
		}
	}

	private void set(Fill fill) {
		if (room(fill.room) != null) {
			fills[fill.room] = fill;
			wet = true;
		}
	}

	/** Из отсека вычерпали или в него подлили. Новый уровень движок назовёт в следующем тике, а сколько осталось, надо знать уже сейчас. */
	void pour(int room, float water) {
		Fill now = fill(room);
		if (now != null) {
			fills[room] = water > 0 ? new Fill(room, now.fluid, water, now.level) : null;
			wet = Arrays.stream(fills).anyMatch(Objects::nonNull);
		}
	}

	/** Налитое между двумя мигами: где вода есть в обоих, она поднимается ровно. */
	public static List<Fill> between(List<Fill> from, List<Fill> to, float part) {
		if (from == to || part <= 0) {
			return from;
		}
		if (part >= 1) {
			return to;
		}
		List<Fill> between = new ArrayList<>(to.size());
		for (Fill next : to) {
			Fill last = null;
			for (Fill fill : from) {
				last = fill.room == next.room ? fill : last;
			}
			between.add(last == null || last.fluid != next.fluid ? next
					: new Fill(next.room, next.fluid, last.water + (next.water - last.water) * part, last.level + (next.level - last.level) * part));
		}
		return between;
	}
}
