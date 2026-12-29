package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Устройство, которое стало работать заметно сильнее или слабее. */
public final class Worked {
	/** Байт в сообщении. */
	public static final int SIZE = 25;

	public long body;
	public int cellX, cellY, cellZ;
	public int slot;
	/** Сила в среднем за тик, Н: у тяги — вдоль неё, у крыла — вдоль нормали. У гироскопа — момент, Н·м. */
	public float force;

	public void read(ByteBuffer bytes) {
		body = bytes.getLong();
		cellX = bytes.getInt();
		cellY = bytes.getInt();
		cellZ = bytes.getInt();
		slot = bytes.get() & 255;
		force = bytes.getFloat();
	}

	public void write(ByteBuffer bytes) {
		bytes.putLong(body);
		bytes.putInt(cellX);
		bytes.putInt(cellY);
		bytes.putInt(cellZ);
		bytes.put((byte) slot);
		bytes.putFloat(force);
	}
}
