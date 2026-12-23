package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Отсек с жидкостью у тела из {@code Moved}. О каком не сказано, в том сухо. */
public final class Filled {
	/** Байт в сообщении. */
	public static final int SIZE = 25;

	public long body;
	public int room;
	public int kind;
	/** Блоков жидкости. */
	public float water;
	/** Высота её поверхности в мире. */
	public long surface;

	public void read(ByteBuffer bytes) {
		body = bytes.getLong();
		room = bytes.getInt();
		kind = bytes.get() & 255;
		water = bytes.getFloat();
		surface = bytes.getLong();
	}

	public void write(ByteBuffer bytes) {
		bytes.putLong(body);
		bytes.putInt(room);
		bytes.put((byte) kind);
		bytes.putFloat(water);
		bytes.putLong(surface);
	}
}
