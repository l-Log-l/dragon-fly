package dev.dragonfly.engine.protocol;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.nio.ByteBuffer;

/** Номера тел. */
public final class Ids {
	public static final Ids NONE = new Ids();

	private final LongArrayList ids = new LongArrayList();

	public void clear() {
		ids.clear();
	}

	public void add(long id) {
		ids.add(id);
	}

	int size() {
		return 4 + 8 * ids.size();
	}

	void write(ByteBuffer bytes) {
		bytes.putInt(ids.size());
		for (int i = 0; i < ids.size(); i++) {
			bytes.putLong(ids.getLong(i));
		}
	}
}
