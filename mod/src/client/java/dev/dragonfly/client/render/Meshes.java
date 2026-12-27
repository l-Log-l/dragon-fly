package dev.dragonfly.client.render;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * Кто собирает сетки конструкций: {@link MeshBuilder сама игра} или Sodium, если мир рисует он. Каждый кладёт их к себе, поэтому, когда он
 * сменился, собирать нужно всё заново.
 */
public interface Meshes {
	/** Начало кадра: показывает всё, что досчитано. */
	void finish();

	/** Примет ли очередь ещё одну секцию. Без дела рабочие не сидят, даже когда время кадра вышло. */
	boolean open(long deadline);

	/**
	 * Заказывает сетку.
	 *
	 * @param eye откуда смотрят, во дворе
	 * @param now показать уже в этом кадре: он подождёт
	 */
	void build(SectionModel section, Vec3 eye, boolean now);

	/** Упорядочивает прозрачные грани заново; если рабочие заняты — в другой раз. */
	void sort(SectionModel section, Vec3 eye);

	/** Всё заказано: рабочим пора начинать. */
	void start();

	/** @param zero нуль конструкции во дворе */
	Sheet sheet(BlockPos zero);

	/**
	 * Новый смотр: дальше называют всё, что видно в этом кадре.
	 *
	 * @param sun видно солнцу, а не глазу: это тени, которые рисует шейдер-пак
	 */
	default void muster(boolean sun) {
	}

	/** @return {@code false} — рисовать это не ему: у него такого нет */
	default boolean show(Shown part) {
		return false;
	}

	/** Названо всё. */
	default void send() {
	}
}
