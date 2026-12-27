package dev.dragonfly.client.sodium;

import java.util.BitSet;
import net.caffeinemc.mods.sodium.client.gl.arena.staging.StagingBuffer;
import net.caffeinemc.mods.sodium.client.gl.device.CommandList;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.minecraft.core.SectionPos;
import org.jspecify.annotations.Nullable;

/** Область Sodium, но не кусок мира, а 256 мест, которые секции конструкций занимают по мере надобности: чьи они, ей всё равно. */
final class Pack extends RenderRegion {
	private final BitSet taken = new BitSet(REGION_SIZE);
	/** Буферы, в которых уже записано, что ждать тут нечего. */
	private @Nullable DeviceResources met;

	Pack(StagingBuffer staging) {
		super(0, 0, 0, staging);
	}

	/** Даёт секции место. {@code null} — все заняты. */
	@Nullable Berth moor(SectionPos at) {
		int index = taken.nextClearBit(0);
		if (index == REGION_SIZE) {
			return null;
		}
		taken.set(index);
		Berth berth = new Berth(this, index, at);
		addSection(berth);
		return berth;
	}

	void leave(Berth berth) {
		removeSection(berth);
		taken.clear(berth.getSectionIndex());
	}

	/** Sodium растит буферы так, чтобы их хватило и всем пустым местам. У мира они скоро заполнятся, а здесь — может быть, никогда. */
	@Override
	public float getFillFractionInv() {
		return 1;
	}

	/** Освободилось ли в ней хоть что-то. */
	boolean idle() {
		return isEmpty() || getResources() != null && getResources().shouldDelete();
	}

	/** Отдаёт видеопамять, которая больше не нужна. {@code true} — не нужна и сама пачка. */
	boolean tidy(CommandList commands) {
		update(commands);
		if (isEmpty()) {
			delete(commands);
			return true;
		}
		return false;
	}

	/** Новые секции мира Sodium проявляет плавно, а конструкция сменяет блоки мира в одном кадре. */
	void settle() {
		DeviceResources now = getResources();
		if (now != null && now != met) {
			for (int index = 0; index < REGION_SIZE; index++) {
				now.writeMeshTimes(index, -1);
			}
		}
		met = now;
	}

	@Override
	public void delete(CommandList commands) {
		for (int index = taken.nextSetBit(0); index >= 0; index = taken.nextSetBit(index + 1)) {
			getSection(index).delete();
		}
		taken.clear();
		super.delete(commands);
	}
}
