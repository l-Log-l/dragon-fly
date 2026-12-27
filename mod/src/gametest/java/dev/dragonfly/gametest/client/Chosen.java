package dev.dragonfly.gametest.client;

import java.util.Locale;
import java.util.Set;

/** Какие проверки с окном запускать: {@code -Pshow=board,look}. Без этого — все. И с каким шейдер-паком: {@code -Ppack=probe}. */
final class Chosen {
	private static final Set<String> NAMES = Set.of(System.getProperty("dragonfly.tests", "").split(","));
	/** Шейдер-пак и его настройки; пустое — картинку рисует сама игра. */
	static final String PACK = System.getProperty("dragonfly.pack", "");
	/** Таким наш пробный пак рисует мир, как игра без пака. */
	private static final String PLAIN = "probe:VIEW=6";

	private Chosen() {
	}

	static boolean has(String name) {
		return NAMES.contains("") || NAMES.contains(name);
	}

	/** Верны ли цвета на снимке. С паком об ошибке только сказано: небо в нём живёт само, а глаз привыкает к свету, и сверить можно лишь на вид. */
	static void looks(boolean right, String problem, Object... values) {
		if (PACK.isEmpty() || PACK.equals(PLAIN)) {
			Deck.check(right, problem, values);
		} else if (!right) {
			System.out.println("НА ВИД ИНАЧЕ: " + String.format(Locale.ROOT, problem, values));
		}
	}
}
