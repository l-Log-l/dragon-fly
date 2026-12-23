package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;
import org.jspecify.annotations.Nullable;

/**
 * Часть клеток секции.
 *
 * @param all  все клетки
 * @param rows строки по 16 клеток: бит {@code x} строки {@code y * 16 + z}; {@code null} — ни одной клетки или все
 */
public record Mask(boolean all, short @Nullable [] rows) {
	public static final Mask NONE = new Mask(false, null), ALL = new Mask(true, null);

	int size() {
		return rows == null ? 1 : 1 + 2 * rows.length;
	}

	void write(ByteBuffer b) {
		b.put((byte) (rows != null ? 2 : all ? 1 : 0));
		if (rows != null) {
			for (short row : rows) {
				b.putShort(row);
			}
		}
	}
}
