package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

public final class JointView {
	/** Байт в сообщении. */
	public static final int SIZE = 48;

	/** Где второй конец относительно первого: сдвиг и поворот. */
	public float shiftX, shiftY, shiftZ;
	public float swingX, swingY, swingZ;
	/** С какой силой и моментом шарнир держит второе тело, в осях мира. */
	public float forceX, forceY, forceZ;
	public float torqueX, torqueY, torqueZ;

	public void read(ByteBuffer bytes) {
		shiftX = bytes.getFloat();
		shiftY = bytes.getFloat();
		shiftZ = bytes.getFloat();
		swingX = bytes.getFloat();
		swingY = bytes.getFloat();
		swingZ = bytes.getFloat();
		forceX = bytes.getFloat();
		forceY = bytes.getFloat();
		forceZ = bytes.getFloat();
		torqueX = bytes.getFloat();
		torqueY = bytes.getFloat();
		torqueZ = bytes.getFloat();
	}

	public void write(ByteBuffer bytes) {
		bytes.putFloat(shiftX);
		bytes.putFloat(shiftY);
		bytes.putFloat(shiftZ);
		bytes.putFloat(swingX);
		bytes.putFloat(swingY);
		bytes.putFloat(swingZ);
		bytes.putFloat(forceX);
		bytes.putFloat(forceY);
		bytes.putFloat(forceZ);
		bytes.putFloat(torqueX);
		bytes.putFloat(torqueY);
		bytes.putFloat(torqueZ);
	}
}
