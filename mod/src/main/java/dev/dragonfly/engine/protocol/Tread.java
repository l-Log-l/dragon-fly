package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Где существо оказалось. */
public final class Tread {
	/** Байт в сообщении. */
	public static final int SIZE = 150;

	public long feetX, feetY, feetZ;
	public final Footing footing = new Footing();
	public final Spine spine = new Spine();
	/** На сколько за последний тик сдвинулось место, где оно стоит. Того, кто в воздухе, — куда несёт дальше. */
	public float driftX, driftY, driftZ;
	/** Только у переноса: в какой коробке мира ему понадобился рельеф. Дали меньше — надо спросить ещё раз, дав хотя бы это. */
	public long lowX, lowY, lowZ;
	public long highX, highY, highZ;

	public void read(ByteBuffer bytes) {
		feetX = bytes.getLong();
		feetY = bytes.getLong();
		feetZ = bytes.getLong();
		footing.read(bytes);
		spine.read(bytes);
		driftX = bytes.getFloat();
		driftY = bytes.getFloat();
		driftZ = bytes.getFloat();
		lowX = bytes.getLong();
		lowY = bytes.getLong();
		lowZ = bytes.getLong();
		highX = bytes.getLong();
		highY = bytes.getLong();
		highZ = bytes.getLong();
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
		bytes.putLong(lowX);
		bytes.putLong(lowY);
		bytes.putLong(lowZ);
		bytes.putLong(highX);
		bytes.putLong(highY);
		bytes.putLong(highZ);
	}
}
