package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** За что закреплён конец верёвки. */
public final class Tie {
	/** Байт в сообщении. */
	public static final int SIZE = 45;

	/** 0 — за мир или за руку. */
	public long body;
	/** Точка в координатах тела или мира. */
	public long pointX, pointY, pointZ;
	/** Есть ли блок, за который она держится: сквозь него верёвка проходит. */
	public boolean fast;
	public int blockX, blockY, blockZ;

	public void read(ByteBuffer bytes) {
		body = bytes.getLong();
		pointX = bytes.getLong();
		pointY = bytes.getLong();
		pointZ = bytes.getLong();
		fast = bytes.get() != 0;
		blockX = bytes.getInt();
		blockY = bytes.getInt();
		blockZ = bytes.getInt();
	}

	public void write(ByteBuffer bytes) {
		bytes.putLong(body);
		bytes.putLong(pointX);
		bytes.putLong(pointY);
		bytes.putLong(pointZ);
		bytes.put((byte) (fast ? 1 : 0));
		bytes.putInt(blockX);
		bytes.putInt(blockY);
		bytes.putInt(blockZ);
	}
}
