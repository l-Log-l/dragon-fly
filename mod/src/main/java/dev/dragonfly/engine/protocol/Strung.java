package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Верёвка, у которой что-то сменилось. За записью — её изгибы от первого конца, {@code bends} штук. */
public final class Strung {
	/** Байт в сообщении. */
	public static final int SIZE = 28;

	public long cord;
	/** Длина её пути и сколько её выдано, блоков. */
	public float length;
	public float rest;
	/** Натяжение: среднее за тик и наибольшее, Н. */
	public float tension;
	public float strain;
	public int bends;

	public void read(ByteBuffer bytes) {
		cord = bytes.getLong();
		length = bytes.getFloat();
		rest = bytes.getFloat();
		tension = bytes.getFloat();
		strain = bytes.getFloat();
		bends = bytes.getInt();
	}

	public void write(ByteBuffer bytes) {
		bytes.putLong(cord);
		bytes.putFloat(length);
		bytes.putFloat(rest);
		bytes.putFloat(tension);
		bytes.putFloat(strain);
		bytes.putInt(bends);
	}
}
