package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Сообщения подряд в прямом буфере: номер и длина, затем содержимое. Движок читает их прямо отсюда. */
public abstract class Messages {
	/** Длина занимает 24 бита. */
	private static final int MOST = (1 << 24) - 1;

	private ByteBuffer buffer = allocate(1 << 14);

	public static ByteBuffer allocate(int size) {
		return ByteBuffer.allocateDirect(size).order(ByteOrder.LITTLE_ENDIAN);
	}

	protected final ByteBuffer begin(int code, int size) {
		if (size > MOST) {
			throw new IllegalArgumentException("Сообщение " + code + " на " + size + " байт: больше 16 МБ не бывает");
		}
		if (buffer.remaining() < size + 4) {
			ByteBuffer larger = allocate(Math.max(buffer.capacity() * 2, buffer.position() + size + 4));
			larger.put(buffer.flip());
			buffer = larger;
		}
		return buffer.putInt(size << 8 | code);
	}

	/** Записанное: от нуля до {@code position}. */
	public final ByteBuffer buffer() {
		return buffer;
	}

	public final boolean isEmpty() {
		return buffer.position() == 0;
	}

	public final void clear() {
		buffer.clear();
	}
}
