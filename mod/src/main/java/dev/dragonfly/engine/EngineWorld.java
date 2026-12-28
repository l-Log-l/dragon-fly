package dev.dragonfly.engine;

import dev.dragonfly.engine.protocol.Messages;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.engine.protocol.Questions;
import dev.dragonfly.engine.protocol.Settings;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Мир внутри движка: у каждого измерения сервера свой, у клиента свой. Пользуется им один поток.
 *
 * <p>Шаг считается в фоне: {@link #start} возвращается сразу, {@link #finish} ждёт и отдаёт отчёт. Вопрос тоже дожидается шага и
 * видит все приказы, отданные до него.
 */
public final class EngineWorld implements AutoCloseable {
	/** Сколько тиков в куске «чёрного ящика»: в памяти всегда последние 10–20 секунд. */
	private static final int RECORDED = 200;

	private final Orders orders = new Orders();
	private final Questions questions = new Questions();
	private final Engine.Answer answer = new Engine.Answer();
	private final Engine.Answer report = new Engine.Answer();
	private final ByteBuffer input = Messages.allocate(64);
	private final Runnable rebuild;
	private final Settings settings;
	private Engine engine;
	private long id;
	private boolean stepping;
	private boolean recording;
	private long refused;

	/** @param rebuild приказать всё заново: мир пуст, потому что новому движку старый снимок не подошёл */
	public EngineWorld(Settings settings, Runnable rebuild) {
		this.settings = settings;
		this.rebuild = rebuild;
		engine = Engines.enter();
		id = open(engine);
	}

	private long open(Engine engine) {
		input.clear();
		settings.write(input);
		return engine.call(Engine.OPEN, 0, input, null);
	}

	/** Куда писать приказы. Движок получит их перед ближайшим шагом или вопросом. */
	public Orders orders() {
		return orders;
	}

	/** Отдаёт накопленные приказы сейчас: там, где шагов нет, а вопросы редки, их набралось бы слишком много. */
	public void obey() {
		if (!orders.isEmpty()) {
			refused += engine.call(Engine.ORDERS, id, orders.buffer(), null);
			orders.clear();
		}
	}

	/** Сколько приказов движок пропустил с прошлого такого вопроса. Не ноль — мир у него не тот, о каком ему рассказывали. */
	public long refused() {
		long was = refused;
		refused = 0;
		return was;
	}

	/** Что пошло не так у мира, который не делает шагов: остальные говорят об этом в отчёте. */
	public List<String> troubles() {
		questions().troubles();
		return texts(ask());
	}

	/** Сообщения о неполадках: ими кончается и отчёт о шаге. */
	public static List<String> texts(ByteBuffer from) {
		List<String> texts = new ArrayList<>();
		for (int i = from.getInt(); i > 0; i--) {
			int size = from.getInt();
			texts.add(StandardCharsets.UTF_8.decode(from.slice(from.position(), size)).toString());
			from.position(from.position() + size);
		}
		return texts;
	}

	/**
	 * Начинает шаг.
	 *
	 * @param span сколько настоящих секунд он вправе идти: кто за это время не успел, проживёт только начало шага. 0 — предел не по
	 * часам, а по счёту операций, одинаковый на любой машине
	 */
	public void start(float seconds, float span) {
		obey();
		input.clear();
		engine.call(Engine.START, id, input.putFloat(seconds).putFloat(span), null);
		stepping = true;
	}

	/**
	 * Законы, которые меняются на ходу. О том, что и так известно, движку не говорят, поэтому звать можно каждый тик.
	 *
	 * @param gravity тяготение, блоков/с²
	 * @param breaks  ломают ли блоки удары
	 * @param threads сколько потоков считают; 0 — пусть решает движок. Ответ от этого не зависит, только скорость
	 */
	public void tune(float gravity, boolean breaks, int threads) {
		if (settings.gravity != gravity) {
			settings.gravity = gravity;
			orders.gravity(gravity);
		}
		if (settings.breaks != breaks) {
			settings.breaks = breaks;
			orders.breaks(breaks);
		}
		if (settings.threads != threads) {
			settings.threads = threads;
			orders.threads(threads);
		}
	}

	/** Отчёт о шаге — действителен до следующего шага; {@code null}, если шага не было. */
	public @Nullable ByteBuffer finish() {
		if (!stepping) {
			return null;
		}
		stepping = false;
		engine.call(Engine.FINISH, id, null, report);
		return report.buffer;
	}

	/** Куда писать вопрос. */
	public Questions questions() {
		questions.clear();
		return questions;
	}

	/** Ответ на записанный вопрос — действителен до следующего. */
	public ByteBuffer ask() {
		obey();
		engine.call(Engine.ASK, id, questions.buffer(), answer);
		return answer.buffer;
	}

	/** Включает «чёрный ящик»: движок помнит последние секунды, их можно проиграть бит в бит. */
	public void record(boolean on) {
		input.clear();
		engine.call(Engine.RECORD, id, input.putInt(on ? RECORDED : 0), null);
		recording = on;
	}

	public boolean records() {
		return recording;
	}

	/** Записанное. Проигрывает его {@code cargo run -p bridge --bin replay}. */
	public ByteBuffer recording() {
		Engine.Answer all = new Engine.Answer();
		engine.call(Engine.RECORDING, id, null, all);
		return all.buffer;
	}

	/** Появился ли новый движок, и пора ли {@linkplain #follow переезжать}. */
	public boolean outdated() {
		return engine != Engines.current();
	}

	/**
	 * Переезжает в новый движок, если он появился. Звать между {@link #finish} и {@link #start}.
	 *
	 * @return переехал ли
	 */
	public boolean follow() {
		if (!outdated()) {
			return false;
		}
		Engine next = Engines.enter();
		obey();
		Engine.Answer snapshot = new Engine.Answer();
		engine.call(Engine.SAVE, id, null, snapshot);
		ByteBuffer moving = Messages.allocate(4 + snapshot.buffer.limit()).putInt(settings.threads).put(snapshot.buffer);
		boolean fits = true;
		long there;
		try {
			there = next.call(Engine.LOAD, 0, moving, null);
		} catch (EngineException other) {
			Engines.LOG.warn("Мир собирается заново: {}", other.getMessage());
			there = open(next);
			fits = false;
		}
		engine.call(Engine.CLOSE, id, null, null);
		Engines.leave(engine);
		engine = next;
		id = there;
		if (!fits) {
			rebuild.run();
		}
		if (recording) {
			record(true);
		}
		return true;
	}

	/** Из какого файла работает его движок. */
	public Path library() {
		return engine.library();
	}

	@Override
	public void close() {
		engine.call(Engine.CLOSE, id, null, null);
		Engines.leave(engine);
	}
}
