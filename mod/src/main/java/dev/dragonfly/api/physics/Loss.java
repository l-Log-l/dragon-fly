package dev.dragonfly.api.physics;

/** Отчего соединения не стало. */
public enum Loss {
	/** Не выдержало: сила оказалась больше его прочности. */
	BROKEN,
	/** Блока, за который оно держалось, больше нет. */
	UNHOOKED,
	/** Его {@linkplain Joint#remove убрали}. */
	REMOVED
}
