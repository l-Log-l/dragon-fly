package dev.dragonfly.api.physics;

/** Отчего не стало {@linkplain Joint соединения} или {@linkplain Rope верёвки}. */
public enum Loss {
	/** Не выдержало: сила оказалась больше его прочности. */
	BROKEN,
	/** Блока, за который оно держалось, больше нет, или конец отвязали. */
	UNHOOKED,
	/** Его убрал мод: {@link Joint#remove}, {@link Rope#remove}. */
	REMOVED,
	/** Перерезали или пережгли. Так бывает только с верёвкой. */
	CUT
}
