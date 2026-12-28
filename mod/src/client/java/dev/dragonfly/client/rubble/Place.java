package dev.dragonfly.client.rubble;

import dev.dragonfly.construct.Hull;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Место, где всё это летает: мир вокруг игрока или островок в настройках. Блоки тел лежат там же, где и блоки мира, только далеко в стороне. */
public interface Place {
	BlockGetter blocks();

	/** Тела, которые могут быть у этой точки. */
	Iterable<? extends Hull> near(double x, double y, double z);

	/** Тело с этим номером; {@code null} — его здесь нет. */
	@Nullable Hull hull(long id);

	/** Чьи блоки лежат в этом столбце; {@code null} — самого мира. */
	@Nullable Hull owner(double x, double z);

	/** Чьи блоки там лежали: тела, которое разбилось целиком, уже нет, а осколки его ещё впереди. */
	@Nullable Hull whose(double x, double z);

	/** Мокро ли в этой точке. {@code cell} — её клетка. */
	boolean wet(BlockPos cell, double x, double y, double z);

	boolean rains(BlockPos cell);

	/** Сколько света в клетке, в том виде, в каком его держит игра. */
	int light(BlockPos cell);

	/** На что умножить картинку блока: трава и листва в ней серые, и цвет зависит от места. */
	int tint(BlockState state, BlockPos pos);

	/** Сколько отсюда до глаз, блоков. */
	double far(Vec3 at);

	RandomSource random();

	/**
	 * Осколок стукнулся.
	 *
	 * @param size   его ширина, блоков
	 * @param speed  блоков в секунду
	 * @param on     обо что
	 * @param moment на какой доле тика
	 */
	void knock(BlockState of, double size, double speed, BlockState on, double moment, double x, double y, double z);
}
