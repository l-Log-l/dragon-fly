package dev.dragonfly.api.device;

import dev.dragonfly.device.Flywheel;
import org.jetbrains.annotations.ApiStatus;

/**
 * Гироскоп: поворачивает корабль, ни во что не упираясь. Слушается {@link Helm штурвала}, а без него делает, что велено: {@link #level} и
 * {@link #still}.
 *
 * <pre>{@code Gyro.of(100_000).level()   // сам держит палубу ровно}</pre>
 */
@ApiStatus.NonExtendable
public interface Gyro extends Device {
	/** @param most самый большой момент, Н·м. Корабль в десять тонн и десять блоков длиной сто тысяч развернут за пару секунд */
	static Gyro of(double most) {
		return Flywheel.of(most);
	}

	/** Без штурвала возвращает палубу к горизонту. Куда смотрит нос, ему всё равно. */
	Gyro level();

	/** Без штурвала гасит всякое вращение. */
	Gyro still();
}
