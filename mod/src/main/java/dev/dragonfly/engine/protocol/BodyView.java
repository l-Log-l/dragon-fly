package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

public final class BodyView {
	/** Байт в сообщении. */
	public static final int SIZE = 94;

	public Pose pose = Pose.ZERO;
	public float velocityX, velocityY, velocityZ;
	public float spinX, spinY, spinZ;
	public float mass;
	/** Центр масс в координатах тела. */
	public long centerX, centerY, centerZ;
	public boolean free;
	public boolean asleep;

	public void read(ByteBuffer bytes) {
		pose = Pose.read(bytes);
		velocityX = bytes.getFloat();
		velocityY = bytes.getFloat();
		velocityZ = bytes.getFloat();
		spinX = bytes.getFloat();
		spinY = bytes.getFloat();
		spinZ = bytes.getFloat();
		mass = bytes.getFloat();
		centerX = bytes.getLong();
		centerY = bytes.getLong();
		centerZ = bytes.getLong();
		free = bytes.get() != 0;
		asleep = bytes.get() != 0;
	}

	public void write(ByteBuffer bytes) {
		pose.write(bytes);
		bytes.putFloat(velocityX);
		bytes.putFloat(velocityY);
		bytes.putFloat(velocityZ);
		bytes.putFloat(spinX);
		bytes.putFloat(spinY);
		bytes.putFloat(spinZ);
		bytes.putFloat(mass);
		bytes.putLong(centerX);
		bytes.putLong(centerY);
		bytes.putLong(centerZ);
		bytes.put((byte) (free ? 1 : 0));
		bytes.put((byte) (asleep ? 1 : 0));
	}
}
