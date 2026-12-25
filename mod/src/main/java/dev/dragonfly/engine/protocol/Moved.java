package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Тело, у которого что-то сменилось. */
public final class Moved {
	/** Байт в сообщении. */
	public static final int SIZE = 106;

	public long body;
	public Pose pose = Pose.ZERO;
	/** Скорость центра масс, блоков/с, и вращение, рад/с. */
	public float velocityX, velocityY, velocityZ;
	public float spinX, spinY, spinZ;
	/** кг. */
	public float mass;
	/** Центр масс в осях тела, от его нуля. */
	public long centerX, centerY, centerZ;
	public boolean asleep;
	/** Номер корпуса. Сменился — отсеки другие, их даст вопрос {@code Rooms}. 0 — корпус ещё не искали. */
	public int hull;
	/** Есть ли вода вокруг или внутри: иначе до отсеков пока никому дела нет. */
	public boolean soaked;

	public void read(ByteBuffer bytes) {
		body = bytes.getLong();
		pose = Pose.read(bytes);
		velocityX = bytes.getFloat();
		velocityY = bytes.getFloat();
		velocityZ = bytes.getFloat();
		spinX = bytes.getFloat();
		spinY = bytes.getFloat();
		spinZ = bytes.getFloat();
		mass = bytes.getFloat();
		centerX = bytes.getLong();
		centerY = bytes.getLong();
		centerZ = bytes.getLong();
		asleep = bytes.get() != 0;
		hull = bytes.getInt();
		soaked = bytes.get() != 0;
	}

	public void write(ByteBuffer bytes) {
		bytes.putLong(body);
		pose.write(bytes);
		bytes.putFloat(velocityX);
		bytes.putFloat(velocityY);
		bytes.putFloat(velocityZ);
		bytes.putFloat(spinX);
		bytes.putFloat(spinY);
		bytes.putFloat(spinZ);
		bytes.putFloat(mass);
		bytes.putLong(centerX);
		bytes.putLong(centerY);
		bytes.putLong(centerZ);
		bytes.put((byte) (asleep ? 1 : 0));
		bytes.putInt(hull);
		bytes.put((byte) (soaked ? 1 : 0));
	}
}
