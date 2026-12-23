package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;
import java.util.Arrays;

/** Коробки рельефа вокруг существа, от общей точки: нижний угол, верхний угол, в блоках. */
public final class Solids {
	private float[] corners = new float[6 * 16];
	private int size;

	public void clear() {
		size = 0;
	}

	public void add(double lowX, double lowY, double lowZ, double highX, double highY, double highZ) {
		if (size == corners.length) {
			corners = Arrays.copyOf(corners, size * 2);
		}
		corners[size++] = (float) lowX;
		corners[size++] = (float) lowY;
		corners[size++] = (float) lowZ;
		corners[size++] = (float) highX;
		corners[size++] = (float) highY;
		corners[size++] = (float) highZ;
	}

	int size() {
		return 4 + size * 4;
	}

	void write(ByteBuffer b) {
		b.putInt(size / 6);
		for (int i = 0; i < size; i++) {
			b.putFloat(corners[i]);
		}
	}
}
