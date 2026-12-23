package dev.dragonfly.gametest.client;

import java.util.Set;

/** Какие проверки с окном запускать: {@code -Pshow=board,look}. Без этого — все. */
final class Chosen {
	private static final Set<String> NAMES = Set.of(System.getProperty("dragonfly.tests", "").split(","));

	private Chosen() {
	}

	static boolean has(String name) {
		return NAMES.contains("") || NAMES.contains(name);
	}
}
