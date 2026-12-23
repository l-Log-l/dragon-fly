package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

/** Форма блока: коробки подряд по шесть чисел — нижний угол, верхний угол, в 1/256 блока. */
public record Boxes(short[] corners) {
	public static final Boxes EMPTY = new Boxes(new short[0]);
	public static final Boxes CUBE = new Boxes(new short[] {0, 0, 0, 256, 256, 256});

	public boolean isEmpty() {
		return corners.length == 0;
	}

	int size() {
		return 4 + corners.length * 2;
	}

	void write(ByteBuffer b) {
		b.putInt(corners.length / 6);
		for (short corner : corners) {
			b.putShort(corner);
		}
	}
}
