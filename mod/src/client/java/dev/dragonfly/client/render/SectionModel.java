package dev.dragonfly.client.render;

import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import org.jspecify.annotations.Nullable;

/** Сетка одной секции конструкции: та же, что у секций мира, но живёт отдельно от них. */
final class SectionModel {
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

	SectionModel(long node, BlockPos zero) {
		this.node = node;
		x = SectionPos.sectionToBlockCoord(SectionPos.x(node)) - zero.getX();
		y = SectionPos.sectionToBlockCoord(SectionPos.y(node)) - zero.getY();
		z = SectionPos.sectionToBlockCoord(SectionPos.z(node)) - zero.getZ();
	}

	void show(@Nullable CompiledSectionMesh next) {
		if (mesh != null) {
			mesh.close();
		}
		mesh = next;
	}

	void close() {
		gone = true;
		show(null);
	}
}
