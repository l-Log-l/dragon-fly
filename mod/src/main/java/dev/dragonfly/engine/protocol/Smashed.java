package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Блок, сломанный ударом. У движка его уже нет. Игра против — пришлёт секцию заново, и он вернётся. */
public final class Smashed {
	/** Байт в сообщении. */
	public static final int SIZE = 32;

	/** Чей он; 0 — рельефа. */
	public long body;
	public int blockX, blockY, blockZ;
	/** Обо что сломался; 0 — о рельеф, −1 — о границу мира. */
	public long by;
	/** Скорость сближения. */
	public float speed;

	public void read(ByteBuffer bytes) {
		body = bytes.getLong();
		blockX = bytes.getInt();
		blockY = bytes.getInt();
		blockZ = bytes.getInt();
		by = bytes.getLong();
		speed = bytes.getFloat();
	}

	public void write(ByteBuffer bytes) {
		bytes.putLong(body);
		bytes.putInt(blockX);
		bytes.putInt(blockY);
		bytes.putInt(blockZ);
		bytes.putLong(by);
		bytes.putFloat(speed);
	}
}
