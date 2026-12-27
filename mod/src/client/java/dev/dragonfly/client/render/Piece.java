package dev.dragonfly.client.render;

import dev.dragonfly.client.light.Shine;

/** Часть картинки конструкции: секция её блоков или вода в этой секции. */
public interface Piece {
	// угол куба 16×16×16, в котором она вся, — от нуля конструкции; от него отсчитаны и вершины

	int x();

	int y();

	int z();

	/** Движет ли её блоки волна и как: {@link Shine#LOOSE}, {@link Shine#SMOOTH} или никак. */
	default int wave() {
		return 0;
	}

	/** Что рисовать в этом кадре. */
	Mesh shown();
}
