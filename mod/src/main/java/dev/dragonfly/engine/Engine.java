package dev.dragonfly.engine;

import dev.dragonfly.engine.protocol.Messages;
import dev.dragonfly.engine.protocol.Protocol;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/** Открытая библиотека движка. Вызывать можно из любых потоков: каждый мир ждёт своей очереди сам. */
public final class Engine {
	// номера функций — crates/bridge/src/engine.rs, модуль function
	static final int ABOUT = 1;
	static final int FAULT = 2;
	static final int OPEN = 3;
	static final int CLOSE = 4;
	static final int ORDERS = 5;
	static final int START = 6;
	static final int FINISH = 7;
	static final int ASK = 8;
	static final int SAVE = 9;
	static final int LOAD = 10;
	static final int REST = 11;
	static final int RECORD = 12;
	static final int RECORDING = 13;

	private static final long FAILED = -1;
	/** Ответ не поместился: нужно {@code SHORT - ответ} байт, сам он ждёт в {@link #REST}. */
	private static final long SHORT = -2;

	private final long id;
	private final Path library;

	private Engine(long id, Path library) {
		this.id = id;
		this.library = library;
	}

	/** Открывает библиотеку. Чужой файл и другая версия протокола — отказ с объяснением. */
	static Engine open(Path library) {
		byte[] path = library.toString().getBytes(StandardCharsets.UTF_8);
		ByteBuffer input = Messages.allocate(path.length).put(path);
		ByteBuffer why = Messages.allocate(2000);
		long id = Native.open(Native.address(input), path.length, Protocol.STAMP, Native.address(why), why.capacity());
		if (id < 0) {
			throw new EngineException(text(why.limit((int) (-1 - id))));
		}
		return new Engine(id, library);
	}

	void close() {
		Native.close(id);
	}

	public Path library() {
		return library;
	}

	/** Версия, вид сборки и отпечаток протокола. */
	public String about() {
		Answer answer = new Answer();
		call(ABOUT, 0, null, answer);
		return text(answer.buffer);
	}

	/**
	 * Единственный вызов движка.
	 *
	 * @param input  вход от нуля до {@code position}; {@code null} — пустой
	 * @param answer куда положить ответ; {@code null} — ответ не нужен
	 * @return номер мира у {@link #OPEN} и {@link #LOAD}, число пропущенных приказов у {@link #ORDERS}, у остальных — длина ответа
	 */
	long call(int function, long world, ByteBuffer input, Answer answer) {
		long from = input == null ? 0 : Native.address(input);
		int size = input == null ? 0 : input.position();
		long to = answer == null ? 0 : Native.address(answer.buffer);
		int space = answer == null ? 0 : answer.buffer.capacity();
		long result = Native.call(id, function, world, from, size, to, space);
		if (result == FAILED) {
			throw new EngineException(fault());
		}
		if (result <= SHORT) {
			if (answer == null) {
				throw new EngineException("Ответ функции " + function + " никто не ждал");
			}
			answer.buffer = Messages.allocate(Math.toIntExact(SHORT - result) * 3 / 2);
			result = Native.call(id, REST, world, 0, 0, Native.address(answer.buffer), answer.buffer.capacity());
			if (result < 0) {
				throw new EngineException(fault());
			}
		}
		if (answer != null) {
			answer.buffer.clear().limit((int) result);
		}
		return result;
	}

	private String fault() {
		ByteBuffer why = Messages.allocate(4000);
		long size = Native.call(id, FAULT, 0, 0, 0, Native.address(why), why.capacity());
		return size < 0 ? "Движок закрыт" : text(why.limit((int) size));
	}

	private static String text(ByteBuffer buffer) {
		return StandardCharsets.UTF_8.decode(buffer.duplicate().rewind()).toString();
	}

	/** Место для ответа: растёт, когда ответ не помещается. */
	static final class Answer {
		ByteBuffer buffer = Messages.allocate(1 << 14);
	}
}
