package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Существо. */
public final class Walker {
	/** Байт в сообщении. */
	public static final int SIZE = 102;

	/** Середина подошвы. */
	public long feetX, feetY, feetZ;
	public float width;
	public float height;
	/** На ступень не выше этой поднимается само. */
	public float step;
	public final Footing footing = new Footing();
	public final Spine spine = new Spine();

	public void read(ByteBuffer bytes) {
		feetX = bytes.getLong();
		feetY = bytes.getLong();
		feetZ = bytes.getLong();
		width = bytes.getFloat();
		height = bytes.getFloat();
		step = bytes.getFloat();
		footing.read(bytes);
		spine.read(bytes);
	}

	public void write(ByteBuffer bytes) {
		bytes.putLong(feetX);
		bytes.putLong(feetY);
		bytes.putLong(feetZ);
		bytes.putFloat(width);
		bytes.putFloat(height);
		bytes.putFloat(step);
		footing.write(bytes);
		spine.write(bytes);
	}
}
