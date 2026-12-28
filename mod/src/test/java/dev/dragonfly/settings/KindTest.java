package dev.dragonfly.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** Что бы ни написали в файле, прислали по сети или набрали в команде, значение выйдет годным — или не выйдет совсем. */
class KindTest {
	private enum Mood {
		CALM, VERY_ANGRY
	}

	private static final Kind.Number NUMBER = new Kind.Number(-5, 300);
	private static final Kind.Part PART = new Kind.Part();
	private static final Kind.Choice<Mood> MOOD = new Kind.Choice<>(Mood.class);

	@Test
	void nonsense_is_not_a_value() {
		for (String text : new String[] {"", " ", "да", "1e400", "NaN", "Infinity", "0x10", "99999999999"}) {
			assertNull(NUMBER.read(text), text);
			assertNull(PART.read(text.equals("99999999999") || text.equals("0x10") ? "" : text), text);
			assertNull(new Kind.Toggle().read(text), text);
			assertNull(MOOD.read(text), text);
		}
	}

	@Test
	void limits_hold() {
		assertEquals(300, NUMBER.fit(1000));
		assertEquals(-5, NUMBER.fit(-1000));
		assertEquals(1, PART.read("7"));
		assertEquals(0, PART.read("-0.5"));
	}

	/** Записанное читается тем же, а доля после ползунка не обрастает хвостом. */
	@Test
	void what_is_written_is_read_back() {
		assertEquals("0.3", PART.write(PART.fit(0.1 + 0.2)));
		assertEquals(0.3, PART.read("0.3"));
		assertEquals("very_angry", MOOD.write(Mood.VERY_ANGRY));
		assertEquals(Mood.VERY_ANGRY, MOOD.read("very_angry"));
		assertEquals(-5, NUMBER.read(NUMBER.write(-5)));
	}
}
