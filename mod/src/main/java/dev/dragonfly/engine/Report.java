package dev.dragonfly.engine;

import dev.dragonfly.engine.protocol.Bend;
import dev.dragonfly.engine.protocol.Cracked;
import dev.dragonfly.engine.protocol.Filled;
import dev.dragonfly.engine.protocol.Head;
import dev.dragonfly.engine.protocol.Loose;
import dev.dragonfly.engine.protocol.Moved;
import dev.dragonfly.engine.protocol.Pressed;
import dev.dragonfly.engine.protocol.Smashed;
import dev.dragonfly.engine.protocol.Snapped;
import dev.dragonfly.engine.protocol.Struck;
import dev.dragonfly.engine.protocol.Strung;
import dev.dragonfly.engine.protocol.Torn;
import dev.dragonfly.engine.protocol.Worked;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Отчёт о шаге: читает его от начала до конца. Что в нём за чем идёт, сказано у {@link Head}, и знать об этом больше никому не нужно. */
public final class Report {
	/** Кому рассказать. Записи — одни на весь отчёт: что нужно дольше, пусть переписывает к себе. */
	public interface Listener {
		default void moved(Moved now) {
		}

		default void filled(Filled now) {
		}

		default void struck(Struck now) {
		}

		default void smashed(Smashed now) {
		}

		default void cracked(Cracked now) {
		}

		/** От тела отвалился кусок. Вернуть — кому назвать его клетки; {@code null} — никому. */
		default @Nullable Cells loose(Loose now) {
			return null;
		}

		/** Шарнир не выдержал. В движке его больше нет. */
		default void snapped(Snapped now) {
		}

		default void pressed(Pressed now) {
		}

		/** У верёвки что-то сменилось: длина, натяжение или то, как она идёт. Изгибы — от первого её конца. */
		default void strung(Strung now, List<Bend> bends) {
		}

		/** Верёвка порвалась. В движке её больше нет. */
		default void torn(Torn now) {
		}

		/** Устройство стало работать заметно сильнее или слабее. */
		default void worked(Worked now) {
		}

		/** Движку нужна эта секция рельефа: рядом с ней скоро окажется тело. */
		default void wanted(int x, int y, int z) {
		}

		/** Эту он забыл. */
		default void forgotten(int x, int y, int z) {
		}

		/** Что-то пошло не так. */
		default void trouble(String text) {
		}
	}

	/** Клетки куска, от нуля тела. */
	public interface Cells {
		void add(int x, int y, int z);
	}

	private final Moved moved = new Moved();
	private final Filled filled = new Filled();
	private final Struck struck = new Struck();
	private final Smashed smashed = new Smashed();
	private final Cracked cracked = new Cracked();
	private final Loose loose = new Loose();
	private final Snapped snapped = new Snapped();
	private final Pressed pressed = new Pressed();
	private final Strung strung = new Strung();
	/** Запас записей: сколько изгибов бывает разом, заранее не сказать. */
	private final List<Bend> bends = new ArrayList<>();
	private final Torn torn = new Torn();
	private final Worked worked = new Worked();
	/** Итоги последнего шага. */
	public final Head head = new Head();

	public void read(ByteBuffer from, Listener to) {
		head.read(from);
		for (int i = from.getInt(); i > 0; i--) {
			moved.read(from);
			to.moved(moved);
		}
		for (int i = from.getInt(); i > 0; i--) {
			filled.read(from);
			to.filled(filled);
		}
		for (int i = from.getInt(); i > 0; i--) {
			struck.read(from);
			to.struck(struck);
		}
		for (int i = from.getInt(); i > 0; i--) {
			smashed.read(from);
			to.smashed(smashed);
		}
		for (int i = from.getInt(); i > 0; i--) {
			cracked.read(from);
			to.cracked(cracked);
		}
		for (int i = from.getInt(); i > 0; i--) {
			loose.read(from);
			cells(from, to.loose(loose));
		}
		for (int i = from.getInt(); i > 0; i--) {
			snapped.read(from);
			to.snapped(snapped);
		}
		for (int i = from.getInt(); i > 0; i--) {
			pressed.read(from);
			to.pressed(pressed);
		}
		for (int i = from.getInt(); i > 0; i--) {
			strung.read(from);
			for (int j = 0; j < strung.bends; j++) {
				if (j == bends.size()) {
					bends.add(new Bend());
				}
				bends.get(j).read(from);
			}
			to.strung(strung, bends.subList(0, strung.bends));
		}
		for (int i = from.getInt(); i > 0; i--) {
			torn.read(from);
			to.torn(torn);
		}
		for (int i = from.getInt(); i > 0; i--) {
			worked.read(from);
			to.worked(worked);
		}
		for (int i = from.getInt(); i > 0; i--) {
			to.wanted(from.getInt(), from.getInt(), from.getInt());
		}
		for (int i = from.getInt(); i > 0; i--) {
			to.forgotten(from.getInt(), from.getInt(), from.getInt());
		}
		EngineWorld.texts(from).forEach(to::trouble);
	}

	/** Секции куска: номер и 256 строк, в каждой по биту на клетку. */
	private void cells(ByteBuffer from, @Nullable Cells to) {
		for (int part = loose.parts; part > 0; part--) {
			int x = from.getInt() << 4, y = from.getInt() << 4, z = from.getInt() << 4;
			for (int row = 0; row < 256; row++) {
				for (int bits = from.getShort() & 0xffff; bits != 0 && to != null; bits &= bits - 1) {
					to.add(x + Integer.numberOfTrailingZeros(bits), y + (row >> 4), z + (row & 15));
				}
			}
		}
	}
}
