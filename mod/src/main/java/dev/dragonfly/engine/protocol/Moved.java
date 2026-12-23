package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Тело, у которого что-то сменилось. */
public final class Moved {
	/** Байт в сообщении. */
	public static final int SIZE = 73;

	public long body;
	public Pose pose = Pose.ZERO;
	public float velocityX, velocityY, velocityZ;
	public float spinX, spinY, spinZ;
	public boolean asleep;

	public void read(ByteBuffer bytes) {
		body = bytes.getLong();
		pose = Pose.read(bytes);
		velocityX = bytes.getFloat();
		velocityY = bytes.getFloat();
		velocityZ = bytes.getFloat();
		spinX = bytes.getFloat();
		spinY = bytes.getFloat();
		spinZ = bytes.getFloat();
		asleep = bytes.get() != 0;
	}

	public void write(ByteBuffer bytes) {
		bytes.putLong(body);
		pose.write(bytes);
		bytes.putFloat(velocityX);
		bytes.putFloat(velocityY);
		bytes.putFloat(velocityZ);
		bytes.putFloat(spinX);
		bytes.putFloat(spinY);
		bytes.putFloat(spinZ);
		bytes.put((byte) (asleep ? 1 : 0));
	}
}
