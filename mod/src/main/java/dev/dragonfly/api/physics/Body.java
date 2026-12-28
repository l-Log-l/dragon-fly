package dev.dragonfly.api.physics;

import dev.dragonfly.api.Construct;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.ApiStatus;

/**
 * Конструкция глазами физики: {@link Construct#body()}. Только на сервере.
 *
 * <p>Килограммы, ньютоны, блоки, секунды и градусы. Направления — в осях мира: тягу двигателя, который смотрит на нос корабля, переведёт
 * {@link Construct#turnToWorld}. А место можно назвать и в мире, и во дворе — поймёт любое.
 *
 * <p>Приказ исполняет ближайший шаг физики, и что из него вышло, видно в начале следующего тика. Закреплённую ничто не сдвинет: силы и скорости
 * она пропустит.
 */
@ApiStatus.NonExtendable
public interface Body {
	/** Масса вместе с водой, что натекла внутрь, кг. Блок камня — 1600. */
	double mass();

	/** Где в мире её центр масс. */
	Vec3 center();

	/** Скорость центра масс, блоков в секунду. */
	Vec3 velocity();

	/** Вращение, градусов в секунду вокруг осей мира: (0, 90, 0) — четверть оборота против часовой стрелки, если смотреть сверху. */
	Vec3 spin();

	/**
	 * Тянет за центр масс, Н: не закрутит. Сила действует один тик, поэтому звать, пока тянет, надо каждый. Висеть в воздухе помогает
	 * {@code mass() * 9.81}.
	 */
	void applyForce(Vec3 force);

	/** То же, но за это место: сила в стороне от центра масс ещё и поворачивает. */
	void applyForce(Vec3 force, Vec3 at);

	/** То же за середину блока. */
	default void applyForce(Vec3 force, BlockPos at) {
		applyForce(force, Vec3.atCenterOf(at));
	}

	/** Крутит, Н·м вокруг осей мира. Тоже на один тик. */
	void applyTorque(Vec3 torque);

	/** Толкает один раз, Н·с. Чтобы прибавить пять блоков в секунду, нужен импульс {@code mass() * 5}. */
	void applyImpulse(Vec3 impulse);

	/** То же в это место: удар в край закрутит. */
	void applyImpulse(Vec3 impulse, Vec3 at);

	/** То же в середину блока. */
	default void applyImpulse(Vec3 impulse, BlockPos at) {
		applyImpulse(impulse, Vec3.atCenterOf(at));
	}

	/** Задаёт скорость центра масс, блоков в секунду. Для живого движения лучше силы: они уступают стене, а скорость — нет. */
	void setVelocity(Vec3 velocity);

	/** Задаёт вращение, градусов в секунду вокруг осей мира. */
	void setSpin(Vec3 spin);

	/** Какая доля тяготения на неё действует: 1 — обычное. */
	double gravity();

	/** Меняет эту долю насовсем: 0 — невесома, меньше нуля — падает вверх. */
	void setGravity(double share);

	/** Закрепляет там, где она есть, хоть в воздухе, — или отпускает. Закреплённая висит и после перезапуска. */
	void setPinned(boolean pinned);
}
