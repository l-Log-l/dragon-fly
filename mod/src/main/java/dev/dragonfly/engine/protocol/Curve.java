package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

/** Кривая: через одно скорость и сила при ней. Скорости растут. */
public record Curve(float... points) {
	int size() {
		return 4 + 4 * points.length;
	}

	void write(ByteBuffer bytes) {
		bytes.putInt(points.length / 2);
		for (float number : points) {
			bytes.putFloat(number);
		}
	}
}
