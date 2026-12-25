package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Начало отчёта о тике. За ним списки, каждый — число и записи: {@code Moved}, {@code Filled}, {@code Struck}, {@code Smashed}, {@code Cracked}, {@code Loose}, {@code Snapped}, {@code Pressed}, {@code Strung}, {@code Torn}, нужные секции рельефа ({@code cell}), забытые секции рельефа ({@code cell}), сообщения о неполадках (длина и текст). */
public final class Head {
	/** Байт в сообщении. */
	public static final int SIZE = 44;

	public long tick;
	/** Сколько микросекунд считался. */
	public int micros;
	public int awake;
	public int asleep;
	public int groups;
	/** Тел, которые ждут загрузки мира. */
	public int waiting;
	/** Групп, расчёт которых оборвался. */
	public int failed;
	/** Групп, у которых работы было больше, чем отпущено на тик: они прожили не весь тик. */
	public int slowed;
	/** Решений, которые не сошлись. */
	public int unsolved;
	public int contacts;

	public void read(ByteBuffer bytes) {
		tick = bytes.getLong();
		micros = bytes.getInt();
		awake = bytes.getInt();
		asleep = bytes.getInt();
		groups = bytes.getInt();
		waiting = bytes.getInt();
		failed = bytes.getInt();
		slowed = bytes.getInt();
		unsolved = bytes.getInt();
		contacts = bytes.getInt();
	}

	public void write(ByteBuffer bytes) {
		bytes.putLong(tick);
		bytes.putInt(micros);
		bytes.putInt(awake);
		bytes.putInt(asleep);
		bytes.putInt(groups);
		bytes.putInt(waiting);
		bytes.putInt(failed);
		bytes.putInt(slowed);
		bytes.putInt(unsolved);
		bytes.putInt(contacts);
	}
}
