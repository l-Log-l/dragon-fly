package dev.dragonfly.client.render;

import java.util.function.Supplier;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;

/** Ждёт, пока секция мира соберёт сетку с тем, что в ней сменилось. */
final class Wait {
	final SectionRenderDispatcher.RenderSection section;
	private final long node;
	/** Где взять её сетку. */
	private final Supplier<SectionMesh> mesh;
	/** Какой та была, когда секцию в последний раз видели устаревшей. */
	private SectionMesh old;
	/** Сменилось ли в ней хоть что-нибудь и собрано ли уже новое. */
	private boolean changed, over;

	Wait(SectionRenderDispatcher.RenderSection section, Supplier<SectionMesh> mesh) {
		this.section = section;
		this.mesh = mesh;
		node = section.getSectionNode();
		look();
	}

	/**
	 * Звать в начале кадра и ещё раз, когда игра уже забрала готовые сетки, а новых не заказала: тогда у чистой секции другая сетка — точно
	 * новая.
	 */
	void look() {
		boolean dirty = section.isDirty();
		changed |= dirty;
		if (section.getSectionNode() != node) {
			over = true; // игрок ушёл, и она занята другим местом
		} else if (dirty || !changed) {
			old = mesh.get();
		} else if (mesh.get() != old) {
			over = true;
		}
	}

	/** Ждать от неё больше нечего. */
	boolean over() {
		return over || !changed;
	}
}
