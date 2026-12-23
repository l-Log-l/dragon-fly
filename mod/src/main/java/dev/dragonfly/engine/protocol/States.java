package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

/**
 * Состояния блоков секции так, как их хранит Minecraft: биты на запись, палитра, слова.
 *
 * @param bits    0 — вся секция из одного состояния
 * @param palette номера состояний; пустая — номера лежат сразу в словах
 */
public record States(int bits, int[] palette, long[] words) {
	private static final long[] NONE = {};

	public static States single(int state) {
		return new States(0, new int[] {state}, NONE);
	}

	int size() {
		return 1 + 4 + palette.length * 4 + 4 + words.length * 8;
	}

	void write(ByteBuffer b) {
		b.put((byte) bits).putInt(palette.length);
		for (int state : palette) {
			b.putInt(state);
		}
		b.putInt(words.length);
		b.asLongBuffer().put(words);
		b.position(b.position() + words.length * 8);
	}
}
