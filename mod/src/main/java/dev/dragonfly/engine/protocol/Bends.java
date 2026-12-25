package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;
import java.util.List;

/** Изгибы верёвки от первого её конца. */
public record Bends(List<Bend> all) {
	int size() {
		return 4 + Bend.SIZE * all.size();
	}

	void write(ByteBuffer bytes) {
		bytes.putInt(all.size());
		all.forEach(bend -> bend.write(bytes));
	}
}
