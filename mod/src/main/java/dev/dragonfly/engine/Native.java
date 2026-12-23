package dev.dragonfly.engine;

import java.nio.ByteBuffer;

/** Загрузчик движка, {@code crates/loader}. Буферы прямые, передаются адресами. */
final class Native {
	private Native() {
	}

	static native long address(ByteBuffer buffer);

	/** Номер открытого движка, а если меньше нуля — {@code -1 - длина} текста ошибки в {@code output}. */
	static native long open(long path, int pathSize, long protocol, long output, int outputSize);

	static native long call(long engine, int function, long world, long input, int inputSize, long output, int outputSize);

	static native void close(long engine);
}
