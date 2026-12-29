package dev.dragonfly.api.device;

import dev.dragonfly.device.Course;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.ApiStatus;

/**
 * Штурвал: чего хотят от корабля. Кому из двигателей, рулей и гироскопов сколько тянуть, решает движок: слушаются все, у кого есть
 * {@link Thrust#steered}, {@link Wing#rudder}, и любой {@link Gyro}. Расставлять их ровно не нужно.
 *
 * <pre>{@code
 * // игрок ведёт: 12 блоков в секунду вперёд, 5 вверх, 30 градусов в секунду поворот
 * Helm.facing(facing).keys(pilot.getLastClientInput(), 12, 5, 30)
 * }</pre>
 *
 * <p>Чего не сказали, то свободно: без {@link #forward} корабль плывёт по инерции, а {@code forward(0)} — тормозит и держится на месте. Не хватает сил на
 * всё — сперва держит палубу, потом курс, а уже потом высоту и ход. Сам штурвал сил не добавляет: чего не могут двигатели, того не будет.
 *
 * <p>Штурвалов может быть сколько угодно, а слушается корабль того, чей приказ сменился последним. Никто не правит — верните {@code null}: двигатели
 * замолчат.
 */
@ApiStatus.NonExtendable
public interface Helm extends Device {
	/** @param bow куда смотрит нос. Только вбок */
	static Helm facing(Direction bow) {
		return Course.facing(bow);
	}

	/** Ход вперёд, блоков в секунду; меньше нуля — назад. С {@link #level} — вдоль земли, а не вдоль палубы. */
	Helm forward(double speed);

	/** Вправо, боком. */
	Helm right(double speed);

	/** Вверх. */
	Helm up(double speed);

	/** Поворот носа вправо, градусов в секунду. */
	Helm turn(double degrees);

	/** Нос вверх, градусов в секунду. Вместе с {@link #level} не действует. */
	Helm pitch(double degrees);

	/** Крен вправо, градусов в секунду. Вместе с {@link #level} не действует. */
	Helm roll(double degrees);

	/** Палубу ровно. */
	Helm level();

	/** Держать её наклонённой: верх корабля смотрит в мире сюда. Так входят в вираж. */
	Helm lean(Vec3 up);

	/** Разгоняться и тормозить не резче, блоков/с². Сначала — 5: на палубе устоит и корова. */
	Helm pace(double acceleration);

	/**
	 * Всё сразу, по клавишам игрока: вперёд и назад — ход, влево и вправо — поворот, прыжок — вверх, бег — вниз. Ничего не нажато — корабль стоит на
	 * месте, палуба ровно. И вбок его не заносит, если есть чему удержать: винтов на корме для этого мало, нужен и поперечный.
	 *
	 * @param keys  {@code player.getLastClientInput()}
	 * @param speed ход, блоков в секунду; назад — вдвое медленнее
	 * @param climb вверх и вниз
	 * @param turn  поворот, градусов в секунду. Быстрый корабль на крутом повороте занесёт: на двенадцати блоках в секунду хватит тридцати
	 */
	default Helm keys(Input keys, double speed, double climb, double turn) {
		return level()
				.forward(keys.forward() == keys.backward() ? 0 : keys.forward() ? speed : -speed / 2)
				.right(0)
				.turn(keys.left() == keys.right() ? 0 : keys.right() ? turn : -turn)
				.up(keys.jump() == keys.sprint() ? 0 : keys.jump() ? climb : -climb);
	}
}
