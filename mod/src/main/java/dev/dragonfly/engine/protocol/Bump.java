package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Чего оно коснулось сбоку или головой. */
public final class Bump {
	/** Байт в сообщении. */
	public static final int SIZE = 40;

	/** 0 — рельеф. */
	public long body;
	public int blockX, blockY, blockZ;
	public float normalX, normalY, normalZ;
	/** На сколько за последний тик эта стена сдвинулась к существу, блоков. */
	public float speed;
	/** Насколько она поддаётся толчку, 1/кг. */
	public float yields;

	public void read(ByteBuffer bytes) {
		body = bytes.getLong();
		blockX = bytes.getInt();
		blockY = bytes.getInt();
		blockZ = bytes.getInt();
		normalX = bytes.getFloat();
		normalY = bytes.getFloat();
		normalZ = bytes.getFloat();
		speed = bytes.getFloat();
		yields = bytes.getFloat();
	}

	public void write(ByteBuffer bytes) {
		bytes.putLong(body);
		bytes.putInt(blockX);
		bytes.putInt(blockY);
		bytes.putInt(blockZ);
		bytes.putFloat(normalX);
		bytes.putFloat(normalY);
		bytes.putFloat(normalZ);
		bytes.putFloat(speed);
		bytes.putFloat(yields);
	}
}
