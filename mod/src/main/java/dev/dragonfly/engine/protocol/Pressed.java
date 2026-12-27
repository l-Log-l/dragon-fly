package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Существо, на которое что-то давит. О том, кого отпустили, говорится ещё раз, с нулевой силой, о спящем — ничего. */
public final class Pressed {
	/** Байт в сообщении. */
	public static final int SIZE = 56;

	public long body;
	/** С какой силой, средняя за тик, Н. */
	public float loadX, loadY, loadZ;
	/** На сколько его сбили с пути, блоков. */
	public float strayedX, strayedY, strayedZ;
	/** С какой скоростью его сносит с пути под конец тика, блоков/с. */
	public float flungX, flungY, flungZ;
	/** Сколько энергии принял на себя сам он, Дж, и кто вложил больше всех (0 — никто). */
	public float bruise;
	public long by;

	public void read(ByteBuffer bytes) {
		body = bytes.getLong();
		loadX = bytes.getFloat();
		loadY = bytes.getFloat();
		loadZ = bytes.getFloat();
		strayedX = bytes.getFloat();
		strayedY = bytes.getFloat();
		strayedZ = bytes.getFloat();
		flungX = bytes.getFloat();
		flungY = bytes.getFloat();
		flungZ = bytes.getFloat();
		bruise = bytes.getFloat();
		by = bytes.getLong();
	}

	public void write(ByteBuffer bytes) {
		bytes.putLong(body);
		bytes.putFloat(loadX);
		bytes.putFloat(loadY);
		bytes.putFloat(loadZ);
		bytes.putFloat(strayedX);
		bytes.putFloat(strayedY);
		bytes.putFloat(strayedZ);
		bytes.putFloat(flungX);
		bytes.putFloat(flungY);
		bytes.putFloat(flungZ);
		bytes.putFloat(bruise);
		bytes.putLong(by);
	}
}
