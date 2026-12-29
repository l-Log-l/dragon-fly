package dev.dragonfly.terrain;

import dev.dragonfly.device.DeviceBook;
import dev.dragonfly.device.Fitting;
import dev.dragonfly.device.Tread;
import dev.dragonfly.engine.protocol.Orders;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

/**
 * Ленты, которые стоят просто на земле. Из всех устройств на земле работают они одни: остальным нечего двигать. Знать о них надо только там, где
 * движок знает рельеф, — рядом с конструкциями.
 *
 * <p>Как и у кораблей, спрашивают блоки лишь в конце тика: отвечает чужой код.
 */
public final class Roads {
	private final ServerLevel level;
	/** Секция — клетка — её лента. */
	private final Long2ObjectOpenHashMap<Long2ObjectOpenHashMap<Tread>> known = new Long2ObjectOpenHashMap<>();
	private final LongOpenHashSet unread = new LongOpenHashSet(), doubts = new LongOpenHashSet();
	private int edition = DeviceBook.edition();

	Roads(ServerLevel level) {
		this.level = level;
	}

	/** Движку рассказали об этой секции: в ней могло смениться всё. */
	void told(long section) {
		unread.add(section);
	}

	/** Блок прежний, но бежать может уже иначе. */
	public void doubt(BlockPos pos) {
		if (known.containsKey(SectionPos.asLong(pos))) {
			doubts.add(pos.asLong());
		}
	}

	/** Движок забыл секцию, а о лентах помнит, пока не скажут. */
	void forget(Orders orders, long section) {
		unread.remove(section);
		Long2ObjectOpenHashMap<Tread> gone = known.remove(section);
		if (gone != null) {
			gone.keySet().forEach(cell -> drop(orders, cell));
		}
	}

	void reset() {
		known.clear();
		unread.clear();
		doubts.clear();
	}

	void tell(Orders orders, LongOpenHashSet present) {
		if (edition != DeviceBook.edition()) {
			edition = DeviceBook.edition();
			unread.addAll(present);
		}
		if (!unread.isEmpty()) {
			LongOpenHashSet now = unread.clone();
			unread.clear();
			now.forEach(section -> read(orders, section));
		}
		if (!doubts.isEmpty()) {
			LongOpenHashSet now = doubts.clone();
			doubts.clear();
			now.forEach(cell -> {
				BlockPos pos = BlockPos.of(cell);
				Long2ObjectOpenHashMap<Tread> here = known.get(SectionPos.asLong(pos));
				if (here != null) {
					set(orders, here, cell, level.isLoaded(pos) ? ask(pos, level.getBlockState(pos)) : null);
				}
			});
		}
	}

	private void read(Orders orders, long key) {
		SectionPos at = SectionPos.of(key);
		LevelChunk chunk = level.getChunkSource().getChunkNow(at.x(), at.z());
		int index = level.getSectionIndexFromSectionY(at.y());
		boolean any = chunk != null && index >= 0 && index < chunk.getSectionsCount() && chunk.getSection(index).maybeHas(DeviceBook::known);
		Long2ObjectOpenHashMap<Tread> was = known.get(key), now = new Long2ObjectOpenHashMap<>();
		if (any) {
			BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
			for (int i = 0; i < 4096; i++) {
				BlockState state = chunk.getSection(index).getBlockState(i & 15, i >> 8, i >> 4 & 15);
				if (DeviceBook.known(state)) {
					pos.set(at.minBlockX() + (i & 15), at.minBlockY() + (i >> 8), at.minBlockZ() + (i >> 4 & 15));
					set(orders, now, pos.asLong(), ask(pos.immutable(), state), was == null ? null : was.get(pos.asLong()));
				}
			}
		}
		if (was != null) {
			for (Long2ObjectMap.Entry<Tread> one : was.long2ObjectEntrySet()) {
				if (!now.containsKey(one.getLongKey())) {
					drop(orders, one.getLongKey());
				}
			}
		}
		if (any) {
			// и пустая запись нужна: блок здесь есть, и побежать он может в любой миг
			known.put(key, now);
		} else {
			known.remove(key);
		}
	}

	private @Nullable Tread ask(BlockPos pos, BlockState state) {
		List<@Nullable Fitting> all = DeviceBook.ask(level, pos, state);
		for (Fitting one : all) {
			if (one instanceof Tread tread && !tread.idle()) {
				return tread;
			}
		}
		return null;
	}

	private void set(Orders orders, Long2ObjectOpenHashMap<Tread> here, long cell, @Nullable Tread tread) {
		Tread was = here.get(cell);
		if (tread == null && was != null) {
			here.remove(cell);
			drop(orders, cell);
		} else {
			set(orders, here, cell, tread, was);
		}
	}

	private static void set(Orders orders, Long2ObjectOpenHashMap<Tread> here, long cell, @Nullable Tread tread, @Nullable Tread was) {
		if (tread != null) {
			here.put(cell, tread);
			if (!tread.equals(was)) {
				tread.fit(orders, 0, BlockPos.of(cell), 0, 0);
			}
		}
	}

	private static void drop(Orders orders, long cell) {
		orders.unfit(0, BlockPos.getX(cell), BlockPos.getY(cell), BlockPos.getZ(cell), 0);
	}
}
