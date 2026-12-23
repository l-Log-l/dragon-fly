package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Где существо оказалось. */
public final class Tread {
	/** Байт в сообщении. */
	public static final int SIZE = 102;

	public long feetX, feetY, feetZ;
	public final Footing footing = new Footing();
	public final Spine spine = new Spine();
	/** На сколько за последний тик сдвинулось место, где оно стоит. Того, кто в воздухе, — куда несёт дальше. */
	public float driftX, driftY, driftZ;

	public void read(ByteBuffer bytes) {
		feetX = bytes.getLong();
		feetY = bytes.getLong();
		feetZ = bytes.getLong();
		footing.read(bytes);
		spine.read(bytes);
		driftX = bytes.getFloat();
		driftY = bytes.getFloat();
		driftZ = bytes.getFloat();
	}

	public void write(ByteBuffer bytes) {
		bytes.putLong(feetX);
		bytes.putLong(feetY);
		bytes.putLong(feetZ);
		footing.write(bytes);
		spine.write(bytes);
		bytes.putFloat(driftX);
		bytes.putFloat(driftY);
		bytes.putFloat(driftZ);
	}
}
