package dev.dragonfly.client.render;

import dev.dragonfly.client.light.Shine;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionBuffers;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import org.jspecify.annotations.Nullable;

/** Сетка одной секции конструкции: та же, что у секций мира, но живёт отдельно от них. */
final class SectionModel implements Piece {
	private static final ChunkSectionLayer[] LAYERS = ChunkSectionLayer.values();

	/** Секция двора. */
	final long node;
	/** Её нижний угол от нуля конструкции. */
	final int x, y, z;
	@Nullable CompiledSectionMesh mesh;
	/** Сетка устарела; {@code urgent} — блок сменил сам игрок. */
	boolean dirty, urgent;
	/** В фоне считается новая сетка или порядок граней. */
	boolean busy;
	/** Секции больше нет: то, что для неё досчитают, никому не нужно. */
	boolean gone;
	/** Блок двора, из которого смотрели, когда упорядочивали прозрачные грани. */
	@Nullable BlockPos sortedFrom;

	// волна

	/** {@link Loose Рыхлая сетка}: пока идёт волна, рисуют её. */
	private @Nullable CompiledSectionMesh loose;
	/** Сколько раз в секции что-то менялось и сколько из них видела рыхлая сетка; -1 — её и не собирали. */
	int version, loosened = -1;
	/** Как её движет волна в этом кадре. */
	int wave;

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
	public void draw(Sink sink) {
		CompiledSectionMesh shown = wave == Shine.LOOSE ? loose : mesh;
		for (ChunkSectionLayer layer : LAYERS) {
			SectionBuffers buffers = shown.getBuffers(layer);
			if (buffers != null) {
				sink.add(layer, buffers.getVertexBuffer(), buffers.getIndexBuffer(), buffers.getIndexBuffer() == null ? null : buffers.getIndexType(), 0, buffers.getIndexCount());
			}
		}
	}

	void show(@Nullable CompiledSectionMesh next) {
		if (mesh != null) {
			mesh.close();
		}
		mesh = next;
	}

	/** Волна пришла и просит рыхлую сетку — или прошла, и та больше не нужна. */
	void loosen(@Nullable CompiledSectionMesh next) {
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
