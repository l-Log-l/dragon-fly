package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Мир при создании. */
public final class Settings {
	/** Байт в сообщении. */
	public static final int SIZE = 18;

	public float gravity;
	/** Высоты мира в секциях, {@code bottom..top}. */
	public int bottom;
	public int top;
	/** Проверять законы физики после каждого решения. */
	public boolean laws;
	/** Ломаются ли блоки от ударов. */
	public boolean breaks;
	/** Сколько потоков; 0 — решит движок. */
	public int threads;

	public void read(ByteBuffer bytes) {
		gravity = bytes.getFloat();
		bottom = bytes.getInt();
		top = bytes.getInt();
		laws = bytes.get() != 0;
		breaks = bytes.get() != 0;
		threads = bytes.getInt();
	}

	public void write(ByteBuffer bytes) {
		bytes.putFloat(gravity);
		bytes.putInt(bottom);
		bytes.putInt(top);
		bytes.put((byte) (laws ? 1 : 0));
		bytes.put((byte) (breaks ? 1 : 0));
		bytes.putInt(threads);
	}
}
