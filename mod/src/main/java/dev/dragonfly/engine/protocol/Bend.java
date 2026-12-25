package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Изгиб верёвки на ребре блока. */
public final class Bend {
	/** Байт в сообщении. */
	public static final int SIZE = 78;

	/** 0 — блок мира. */
	public long body;
	public int blockX, blockY, blockZ;
	/** Коробка его формы, 1/256 блока. */
	public int lowX, lowY, lowZ;
	public int highX, highY, highZ;
	/** Вдоль какой оси ребро. */
	public int axis;
	/** С какой стороны коробки по двум другим осям: бит 1 — с дальней по первой, 2 — по второй. */
	public int side;
	/** Место вдоль ребра. */
	public long along;
	/** То же место точкой в координатах тела или мира. */
	public long pointX, pointY, pointZ;

	public void read(ByteBuffer bytes) {
		body = bytes.getLong();
		blockX = bytes.getInt();
		blockY = bytes.getInt();
		blockZ = bytes.getInt();
		lowX = bytes.getInt();
		lowY = bytes.getInt();
		lowZ = bytes.getInt();
		highX = bytes.getInt();
		highY = bytes.getInt();
		highZ = bytes.getInt();
		axis = bytes.get() & 255;
		side = bytes.get() & 255;
		along = bytes.getLong();
		pointX = bytes.getLong();
		pointY = bytes.getLong();
		pointZ = bytes.getLong();
	}

	public void write(ByteBuffer bytes) {
		bytes.putLong(body);
		bytes.putInt(blockX);
		bytes.putInt(blockY);
		bytes.putInt(blockZ);
		bytes.putInt(lowX);
		bytes.putInt(lowY);
		bytes.putInt(lowZ);
		bytes.putInt(highX);
		bytes.putInt(highY);
		bytes.putInt(highZ);
		bytes.put((byte) axis);
		bytes.put((byte) side);
		bytes.putLong(along);
		bytes.putLong(pointX);
		bytes.putLong(pointY);
		bytes.putLong(pointZ);
	}
}
