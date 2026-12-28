package dev.dragonfly.api.physics;

import dev.dragonfly.construct.Spot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.Nullable;

/**
 * За что держится конец {@linkplain Joint соединения}.
 *
 * <p>Держится он за блок, и всё равно, стоит тот в мире или на конструкции. Блок переехал — постройку собрали, кусок отвалился, корабль сел, —
 * и конец едет за ним сам. Блока не стало — нет и соединения.
 */
@ApiStatus.NonExtendable
public interface Hook {
	/**
	 * За этот блок: за его середину, а назовёте грани — за них.
	 *
	 * <pre>{@code
	 * Hook.block(post)                                    // середина
	 * Hook.block(post, Direction.UP)                      // середина верхней грани: сюда ставят подшипник
	 * Hook.block(post, Direction.EAST, Direction.NORTH)   // ребро между восточной и северной: сюда вешают дверь
	 * }</pre>
	 */
	static Hook block(BlockPos pos, Direction... sides) {
		return Spot.of(pos, sides);
	}

	/**
	 * За этот блок, но в любой точке, хоть и в стороне от него, как на длинной ручке.
	 *
	 * @param at место в мире или во дворе
	 */
	static Hook at(BlockPos pos, Vec3 at) {
		return Spot.of(pos, at);
	}

	/** За место мира, где никакого блока нет: гвоздь в воздухе. Он никуда не переедет и не сломается. */
	static Hook air(Vec3 at) {
		return Spot.air(at);
	}

	/** За какой блок; {@code null} — за место мира. */
	@Nullable BlockPos pos();

	/** Где сама точка. У блока конструкции — во дворе. */
	Vec3 at();
}
