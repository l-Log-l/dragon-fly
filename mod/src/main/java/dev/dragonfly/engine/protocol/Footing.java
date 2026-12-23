package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Опора под ногами. */
public final class Footing {
	/** Байт в сообщении. */
	public static final int SIZE = 57;

	/** 0 — в воздухе, 1 — рельеф, 2 — тело. */
	public int on;
	public long body;
	public int blockX, blockY, blockZ;
	public float normalX, normalY, normalZ;
	/** Место на опоре под серединой подошвы, в координатах тела. */
	public long localX, localY, localZ;

	public void read(ByteBuffer bytes) {
		on = bytes.get() & 255;
		body = bytes.getLong();
		blockX = bytes.getInt();
		blockY = bytes.getInt();
		blockZ = bytes.getInt();
		normalX = bytes.getFloat();
		normalY = bytes.getFloat();
		normalZ = bytes.getFloat();
		localX = bytes.getLong();
		localY = bytes.getLong();
		localZ = bytes.getLong();
	}

	public void write(ByteBuffer bytes) {
		bytes.put((byte) on);
		bytes.putLong(body);
		bytes.putInt(blockX);
		bytes.putInt(blockY);
		bytes.putInt(blockZ);
		bytes.putFloat(normalX);
		bytes.putFloat(normalY);
		bytes.putFloat(normalZ);
		bytes.putLong(localX);
		bytes.putLong(localY);
		bytes.putLong(localZ);
	}
}
