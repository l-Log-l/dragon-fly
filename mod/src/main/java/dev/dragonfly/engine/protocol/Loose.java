package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Кусок, который больше ничем не держится за тело. За записью — {@code parts} его секций: номер от нуля тела ({@code cell}) и 256 строк по 16 клеток ({@code short}), строка {@code y·16 + z}, младший бит — x = 0. */
public final class Loose {
	/** Байт в сообщении. */
	public static final int SIZE = 16;

	public long body;
	/** Блоков в нём. */
	public int count;
	public int parts;

	public void read(ByteBuffer bytes) {
		body = bytes.getLong();
		count = bytes.getInt();
		parts = bytes.getInt();
	}

	public void write(ByteBuffer bytes) {
		bytes.putLong(body);
		bytes.putInt(count);
		bytes.putInt(parts);
	}
}
