package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Удар двух тел за тик: место, блоки и скорость — у самого сильного из касаний, импульс и энергия — у всех вместе. */
public final class Struck {
	/** Байт в сообщении. */
	public static final int SIZE = 88;

	public long a;
	/** 0 — рельеф, −1 — граница мира. */
	public long b;
	public int blockAX, blockAY, blockAZ;
	public int blockBX, blockBY, blockBZ;
	public long pointX, pointY, pointZ;
	/** От {@code b} к {@code a}. */
	public float normalX, normalY, normalZ;
	/** кг·блок/с */
	public float impulse;
	/** Скорость сближения. */
	public float speed;
	/** Сколько энергии удар отнял у тел за тик, Дж: и той, что ушла в сломанные блоки. */
	public float energy;

	public void read(ByteBuffer bytes) {
		a = bytes.getLong();
		b = bytes.getLong();
		blockAX = bytes.getInt();
		blockAY = bytes.getInt();
		blockAZ = bytes.getInt();
		blockBX = bytes.getInt();
		blockBY = bytes.getInt();
		blockBZ = bytes.getInt();
		pointX = bytes.getLong();
		pointY = bytes.getLong();
		pointZ = bytes.getLong();
		normalX = bytes.getFloat();
		normalY = bytes.getFloat();
		normalZ = bytes.getFloat();
		impulse = bytes.getFloat();
		speed = bytes.getFloat();
		energy = bytes.getFloat();
	}

	public void write(ByteBuffer bytes) {
		bytes.putLong(a);
		bytes.putLong(b);
		bytes.putInt(blockAX);
		bytes.putInt(blockAY);
		bytes.putInt(blockAZ);
		bytes.putInt(blockBX);
		bytes.putInt(blockBY);
		bytes.putInt(blockBZ);
		bytes.putLong(pointX);
		bytes.putLong(pointY);
		bytes.putLong(pointZ);
		bytes.putFloat(normalX);
		bytes.putFloat(normalY);
		bytes.putFloat(normalZ);
		bytes.putFloat(impulse);
		bytes.putFloat(speed);
		bytes.putFloat(energy);
	}
}
