package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

public final class RoomView {
	/** Байт в сообщении. */
	public static final int SIZE = 18;

	/** Блоков места. */
	public float volume;
	public int kind;
	/** Блоков жидкости. */
	public float water;
	/** Высота её поверхности в мире, если она есть. */
	public long surface;
	/** Пробит. */
	public boolean leaky;

	public void read(ByteBuffer bytes) {
		volume = bytes.getFloat();
		kind = bytes.get() & 255;
		water = bytes.getFloat();
		surface = bytes.getLong();
		leaky = bytes.get() != 0;
	}

	public void write(ByteBuffer bytes) {
		bytes.putFloat(volume);
		bytes.put((byte) kind);
		bytes.putFloat(water);
		bytes.putLong(surface);
		bytes.put((byte) (leaky ? 1 : 0));
	}
}
