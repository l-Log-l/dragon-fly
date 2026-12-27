package dev.dragonfly.client.sodium;

import dev.dragonfly.client.render.Mesh;
import java.util.List;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.data.BuiltSectionInfo;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.data.DynamicData;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Секция конструкции у Sodium. Собирает он её, как секцию мира, а место в {@link Pack пачке} у неё своё, какое досталось. */
final class Berth extends RenderSection implements Mesh {
	/** Прозрачное упорядочивают заново, когда глаз сдвинется на такую долю расстояния до секции, но не чаще чем через столько блоков. */
	private static final double PART = 1 / 16.0, STEP = 1 / 8.0;

	private final Pack pack;
	private final int index;
	/** Откуда смотрели, когда упорядочивали его в последний раз; {@code null} — ещё не собрана. */
	private @Nullable Vec3 sorted;

	Berth(Pack pack, int index, SectionPos at) {
		super(pack, at.x(), at.y(), at.z());
		this.pack = pack;
		this.index = index;
		setInfo(BuiltSectionInfo.EMPTY);
	}

	Pack pack() {
		return pack;
	}

	@Override
	public int getSectionIndex() {
		return index;
	}

	/** Прозрачные грани лежат по порядку для глаза, который здесь. */
	void sorted(Vec3 eye) {
		sorted = eye;
	}

	@Override
	public boolean unsorted(Vec3 eye) {
		if (sorted == null || !(getTranslucentData() instanceof DynamicData)) {
			return false;
		}
		double x = eye.x - Mth.clamp(eye.x, getOriginX(), getOriginX() + 16), y = eye.y - Mth.clamp(eye.y, getOriginY(), getOriginY() + 16), z = eye.z - Mth.clamp(eye.z, getOriginZ(), getOriginZ() + 16);
		return eye.distanceToSqr(sorted) > Math.max(STEP * STEP, PART * PART * (x * x + y * y + z * z));
	}

	/** Те, что видны и тогда, когда самой секции не видно, конструкции рисуют отдельно. */
	@Override
	public List<BlockEntity> blockEntities() {
		BlockEntity[] its = getCulledBlockEntities();
		return its == null ? List.of() : List.of(its);
	}

	@Override
	public void close() {
		if (!isDisposed()) {
			pack.leave(this);
			delete();
		}
	}
}
