package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Сломанный шарнир: его уже нет. */
public final class Snapped {
	/** Байт в сообщении. */
	public static final int SIZE = 32;

	public long joint;
	public float forceX, forceY, forceZ;
	public float torqueX, torqueY, torqueZ;

	public void read(ByteBuffer bytes) {
		joint = bytes.getLong();
		forceX = bytes.getFloat();
		forceY = bytes.getFloat();
		forceZ = bytes.getFloat();
		torqueX = bytes.getFloat();
		torqueY = bytes.getFloat();
		torqueZ = bytes.getFloat();
	}

	public void write(ByteBuffer bytes) {
		bytes.putLong(joint);
		bytes.putFloat(forceX);
		bytes.putFloat(forceY);
		bytes.putFloat(forceZ);
		bytes.putFloat(torqueX);
		bytes.putFloat(torqueY);
		bytes.putFloat(torqueZ);
	}
}
