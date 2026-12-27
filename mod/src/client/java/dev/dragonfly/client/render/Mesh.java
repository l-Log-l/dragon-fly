package dev.dragonfly.client.render;

import java.util.List;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;

/** Собранная картинка одной секции. Где она лежит — в буферах игры или Sodium, — знает только тот, кто её собрал. */
public interface Mesh extends AutoCloseable {
	/** Сундуки, таблички и всё, что рисуется отдельно от неё. */
	default List<BlockEntity> blockEntities() {
		return List.of();
	}

	/** Пора ли упорядочить её прозрачные грани заново: {@code eye}, глаз во дворе, смотрит на них уже с другой стороны. */
	default boolean unsorted(Vec3 eye) {
		return false;
	}

	@Override
	void close();
}
