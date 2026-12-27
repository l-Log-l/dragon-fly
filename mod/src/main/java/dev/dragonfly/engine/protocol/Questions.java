package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Вопросы миру: ответ нужен сразу. */
public final class Questions extends Messages {

	/**
	 * Шаг существа. Ответ: {@code Tread}, число задетых блоков и по {@code Bump} на каждый.
	 *
	 * @param baseX От какой точки отсчитаны коробки рельефа.
	 * @param through Сквозь какие тела он проходит, только толкая их плечом: игрок сделал этот шаг у себя, где они стояли иначе.
	 */
	public void walk(Walker who, float motionX, float motionY, float motionZ, long baseX, long baseY, long baseZ, Solids boxes, Ids through) {
		ByteBuffer bytes = begin(1, 138 + boxes.size() + through.size());
		who.write(bytes);
		bytes.putFloat(motionX);
		bytes.putFloat(motionY);
		bytes.putFloat(motionZ);
		bytes.putLong(baseX);
		bytes.putLong(baseY);
		bytes.putLong(baseZ);
		boxes.write(bytes);
		through.write(bytes);
	}

	/**
	 * Конструкции сдвинулись: куда уехало или куда вытолкнуто существо. Ответ — как у шага.
	 *
	 * @param driftX Куда за тик несло того, кто в воздухе, блоков.
	 */
	public void carry(Walker who, float driftX, float driftY, float driftZ, long baseX, long baseY, long baseZ, Solids boxes) {
		ByteBuffer bytes = begin(2, 138 + boxes.size());
		who.write(bytes);
		bytes.putFloat(driftX);
		bytes.putFloat(driftY);
		bytes.putFloat(driftZ);
		bytes.putLong(baseX);
		bytes.putLong(baseY);
		bytes.putLong(baseZ);
		boxes.write(bytes);
	}

	/** Какие тела есть в этой коробке мира. Ответ: число и номера. */
	public void near(long lowX, long lowY, long lowZ, long highX, long highY, long highZ) {
		ByteBuffer bytes = begin(3, 48);
		bytes.putLong(lowX);
		bytes.putLong(lowY);
		bytes.putLong(lowZ);
		bytes.putLong(highX);
		bytes.putLong(highY);
		bytes.putLong(highZ);
	}

	/** Что известно о теле. Ответ: есть ли оно и {@code BodyView}. */
	public void body(long body) {
		ByteBuffer bytes = begin(4, 8);
		bytes.putLong(body);
	}

	/**
	 * Отсеки тела: места внутри, куда вода снаружи не попадёт. Ответ: число и по {@code RoomView} на каждый.
	 *
	 * @param cells Нужны ли и сами клетки. Тогда за отсеками — число секций, а в каждой: её номер от нуля тела ({@code cell}), число строк и по записи на строку: какая ({@code byte}, {@code y·16 + z}), клетки в ней ({@code short}, младший бит — x = 0) и чьи они ({@code int}). −1 вместо отсека — блок, который воду не пускает.
	 */
	public void rooms(long body, boolean cells) {
		ByteBuffer bytes = begin(5, 9);
		bytes.putLong(body);
		bytes.put((byte) (cells ? 1 : 0));
	}

	/** Что сейчас с шарниром. Ответ: есть ли он и {@code JointView}. */
	public void joint(long joint) {
		ByteBuffer bytes = begin(6, 8);
		bytes.putLong(joint);
	}

	/** Нет ли в коробке мира блоков конструкций. Ответ: 1 — свободно. Место для существа так не проверить: в осях конструкции оно прямое, и там его видит сама игра. */
	public void fits(long lowX, long lowY, long lowZ, long highX, long highY, long highZ) {
		ByteBuffer bytes = begin(7, 48);
		bytes.putLong(lowX);
		bytes.putLong(lowY);
		bytes.putLong(lowZ);
		bytes.putLong(highX);
		bytes.putLong(highY);
		bytes.putLong(highZ);
	}

	/** Насколько тело поддаётся толчку в этой точке мира вдоль этого направления. Ответ: 1/кг, 0 — тела нет. */
	public void yields(long body, long atX, long atY, long atZ, float alongX, float alongY, float alongZ) {
		ByteBuffer bytes = begin(8, 44);
		bytes.putLong(body);
		bytes.putLong(atX);
		bytes.putLong(atY);
		bytes.putLong(atZ);
		bytes.putFloat(alongX);
		bytes.putFloat(alongY);
		bytes.putFloat(alongZ);
	}

	/** Что пошло не так с прошлого отчёта: миру, который не делает шагов, больше сказать негде. Ответ: число сообщений, а в каждом длина и текст. */
	public void troubles() {
		begin(9, 0);
	}
}
