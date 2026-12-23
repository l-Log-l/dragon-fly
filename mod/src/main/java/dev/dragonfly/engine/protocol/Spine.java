package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** С какой конструкцией существо живёт и как в ней держится. */
public final class Spine {
	/** Байт в сообщении. */
	public static final int SIZE = 9;

	/** 0 — ни с какой. */
	public long body;
	/** Вдоль какой её стороны вытянуто: −x, −y, −z, +x, +y, +z. */
	public int side;

	public void read(ByteBuffer bytes) {
		body = bytes.getLong();
		side = bytes.get() & 255;
	}

	public void write(ByteBuffer bytes) {
		bytes.putLong(body);
		bytes.put((byte) side);
	}
}
