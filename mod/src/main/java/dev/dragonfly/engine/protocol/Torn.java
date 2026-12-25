package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Порвавшаяся верёвка: её уже нет. */
public final class Torn {
	/** Байт в сообщении. */
	public static final int SIZE = 12;

	public long cord;
	public float strain;

	public void read(ByteBuffer bytes) {
		cord = bytes.getLong();
		strain = bytes.getFloat();
	}

	public void write(ByteBuffer bytes) {
		bytes.putLong(cord);
		bytes.putFloat(strain);
	}
}
