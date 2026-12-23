package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Блок, который удар повредил. */
public final class Cracked {
	/** Байт в сообщении. */
	public static final int SIZE = 24;

	/** 0 — рельеф. */
	public long body;
	public int blockX, blockY, blockZ;
	/** Какая доля прочности уже потрачена. */
	public float part;

	public void read(ByteBuffer bytes) {
		body = bytes.getLong();
		blockX = bytes.getInt();
		blockY = bytes.getInt();
		blockZ = bytes.getInt();
		part = bytes.getFloat();
	}

	public void write(ByteBuffer bytes) {
		bytes.putLong(body);
		bytes.putInt(blockX);
		bytes.putInt(blockY);
		bytes.putInt(blockZ);
		bytes.putFloat(part);
	}
}
