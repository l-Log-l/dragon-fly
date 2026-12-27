package dev.dragonfly.client.render;

import dev.dragonfly.client.light.Shine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import org.jspecify.annotations.Nullable;

/** Одна секция конструкции. Сетка у неё такая же, как у секций мира, но живёт отдельно от них. */
public final class SectionModel implements Piece {
	/** Секция двора. */
	public final long node;
	/** Её нижний угол от нуля конструкции. */
	final int x, y, z;
	private @Nullable Mesh mesh;
	/** Сетка устарела; {@code urgent} — блок сменил сам игрок. */
	boolean dirty, urgent;
	private boolean busy, gone;

	// волна

	/** {@link Loose Рыхлая сетка}: пока идёт волна, рисуют её. */
	private @Nullable GameMesh loose;
	/** Сколько раз в секции что-то менялось и сколько из них видела рыхлая сетка; -1 — её и не собирали. */
	int version, loosened = -1;
	/** Как её движет волна в этом кадре. */
	private int wave;

	SectionModel(long node, BlockPos zero) {
		this.node = node;
		x = SectionPos.sectionToBlockCoord(SectionPos.x(node)) - zero.getX();
		y = SectionPos.sectionToBlockCoord(SectionPos.y(node)) - zero.getY();
		z = SectionPos.sectionToBlockCoord(SectionPos.z(node)) - zero.getZ();
	}

	@Override
	public int x() {
		return x;
	}

	@Override
	public int y() {
		return y;
	}

	@Override
	public int z() {
		return z;
	}

	@Override
	public int wave() {
		return wave;
	}

	/**
	 * Решает, как её двигать в этом кадре.
	 *
	 * @param waves идёт ли по конструкции волна
	 * @param many  секций столько, что рыхлых сеток на всех не хватит
	 */
	void ride(boolean waves, boolean many) {
		wave = !waves ? 0 : loose != null ? Shine.LOOSE : many && loosened < 0 ? Shine.SMOOTH : 0;
	}

	@Override
	public Mesh shown() {
		return wave == Shine.LOOSE ? loose : mesh;
	}

	/** Сетка со всеми её блоками; {@code null} — ещё не собрана. */
	public @Nullable Mesh mesh() {
		return mesh;
	}

	/** В фоне считается новая сетка или порядок граней. */
	public boolean busy() {
		return busy;
	}

	public void busy(boolean busy) {
		this.busy = busy;
	}

	/** Секции больше нет: то, что для неё досчитают, никому не нужно. */
	public boolean gone() {
		return gone;
	}

	/** Сетка готова. Та же, что была, могла и смениться сама. */
	public void show(@Nullable Mesh next) {
		if (mesh != null && mesh != next) {
			mesh.close();
		}
		mesh = next;
	}

	/** Волна пришла и просит рыхлую сетку — или прошла, и та больше не нужна. */
	void loosen(@Nullable GameMesh next) {
		if (loose != null) {
			loose.close();
		}
		loose = next;
	}

	void tighten() {
		loosen(null);
		loosened = -1;
		wave = 0;
	}

	void close() {
		gone = true;
		show(null);
		tighten();
	}
}
