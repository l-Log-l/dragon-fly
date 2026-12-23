package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

/** Клетки секции, форма которых зависит от места. Клетки — {@code y << 8 | z << 4 | x}, по возрастанию. */
public record CellShapes(short[] cells, Boxes[] shapes) {
	public static final CellShapes NONE = new CellShapes(new short[0], new Boxes[0]);

	int size() {
		int size = 4;
		for (Boxes shape : shapes) {
			size += 2 + shape.size();
		}
		return size;
	}

	void write(ByteBuffer b) {
		b.putInt(cells.length);
		for (int i = 0; i < cells.length; i++) {
			b.putShort(cells[i]);
			shapes[i].write(b);
		}
	}
}
