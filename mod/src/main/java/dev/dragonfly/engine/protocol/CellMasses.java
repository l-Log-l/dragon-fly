package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

/** Клетки секции, масса которых зависит от содержимого блока, кг. Клетки — {@code y << 8 | z << 4 | x}, по возрастанию. */
public record CellMasses(short[] cells, float[] masses) {
	public static final CellMasses NONE = new CellMasses(new short[0], new float[0]);

	int size() {
		return 4 + cells.length * 6;
	}

	void write(ByteBuffer b) {
		b.putInt(cells.length);
		for (int i = 0; i < cells.length; i++) {
			b.putShort(cells[i]).putFloat(masses[i]);
		}
	}
}
