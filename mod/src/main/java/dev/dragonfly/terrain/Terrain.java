package dev.dragonfly.terrain;

import dev.dragonfly.block.BlockBook;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.construct.Tickets;
import dev.dragonfly.engine.protocol.CellShapes;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.engine.protocol.States;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Рельеф для движка. Он сам просит секции, рядом с которыми скоро окажется тело, и сам забывает лишние; здесь помнят, какие у него
 * есть, и присылают изменённые — целиком и не чаще раза в тик. Пока чанк не загружен, тело у его края ждёт.
 */
public final class Terrain {
	private final ServerLevel level;
	private final Orders orders;
	private final BlockBook book;
	private final LongOpenHashSet present = new LongOpenHashSet();
	private final LongOpenHashSet asked = new LongOpenHashSet();
	private final LongOpenHashSet restless = new LongOpenHashSet();
	/** Где под защитой хоть что-то. */
	private final LongOpenHashSet shielded = new LongOpenHashSet();
	private final Roads roads;

	public Terrain(ServerLevel level, Orders orders, BlockBook book) {
		this.level = level;
		this.orders = orders;
		this.book = book;
		roads = new Roads(level);
	}

	public Roads roads() {
		return roads;
	}

	/** В конце тика: какие ленты на земле побежали и какие встали. */
	public void run() {
		roads.tell(orders, present);
	}

	/** Движку нужна эта секция. Чем быстрее тело, тем дальше от него: туда оно может попасть за тик. */
	public void want(int x, int y, int z) {
		asked.add(SectionPos.asLong(x, y, z));
		if (level.getChunkSource().getChunkNow(x, z) == null) {
			Tickets.want(level, new ChunkPos(x, z));
		}
	}

	/** Движок её забыл. */
	public void forgotten(int x, int y, int z) {
		long key = SectionPos.asLong(x, y, z);
		present.remove(key);
		restless.remove(key);
		shielded.remove(key);
		roads.forget(orders, key);
	}

	/** Движок новый и не знает ничего. */
	public void reset() {
		present.clear();
		asked.clear();
		restless.clear();
		shielded.clear();
		roads.reset();
	}

	/** В секции сменился блок. */
	public void changed(long section) {
		if (present.contains(section)) {
			asked.add(section);
		}
	}

	public void unloaded(ChunkPos chunk) {
		if (present.isEmpty()) {
			return;
		}
		for (int y = level.getMinSectionY(); y <= level.getMaxSectionY(); y++) {
			long key = SectionPos.asLong(chunk.x, y, chunk.z);
			if (present.remove(key)) {
				restless.remove(key);
				shielded.remove(key);
				roads.forget(orders, key);
				orders.forget(chunk.x, y, chunk.z);
			}
		}
	}

	/** Приказывает всё, что движку нужно знать к ближайшему шагу. */
	public void tell() {
		asked.addAll(restless);
		for (LongIterator i = asked.iterator(); i.hasNext(); ) {
			long key = i.nextLong();
			SectionPos at = SectionPos.of(key);
			LevelChunk chunk = level.getChunkSource().getChunkNow(at.x(), at.z());
			if (chunk != null) {
				i.remove();
				tell(key, at, chunk);
			}
		}
	}

	private void tell(long key, SectionPos at, LevelChunk chunk) {
		int index = level.getSectionIndexFromSectionY(at.y());
		if (index < 0 || index >= chunk.getSectionsCount()) {
			return;
		}
		var section = chunk.getSection(index);
		States states = book.states(section);
		CellShapes shapes = book.shapes(section, states, at);
		orders.terrain(at.x(), at.y(), at.z(), states, shapes);
		present.add(key);
		roads.told(key);
		// под защитой может быть и сам блок, который только что поставили
		ServerConstructs.protect(level, at, orders, 0, at, shielded);
		if (book.restless()) {
			restless.add(key);
		} else {
			restless.remove(key);
		}
	}

	/** Сменилось, что под защитой. */
	public void protect() {
		for (long key : present) {
			SectionPos at = SectionPos.of(key);
			ServerConstructs.protect(level, at, orders, 0, at, shielded);
		}
	}

	public int size() {
		return present.size();
	}

	public int waiting() {
		return asked.size();
	}
}
