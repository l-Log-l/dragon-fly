package dev.dragonfly.api.device;

import dev.dragonfly.device.Several;
import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.Nullable;

/**
 * Что блок делает с конструкцией, на которой стоит: {@linkplain Thrust тянет}, {@linkplain Wing ловит поток}, {@linkplain Gyro поворачивает},
 * {@linkplain Ballast тяжелит}, {@linkplain Surface везёт} или {@linkplain Helm говорит, куда ей плыть}.
 *
 * <p>Это описание, а не действие. Силу находит движок, каждый подшаг и вместе со столкновениями, поэтому двигатель, который давит в стену, не
 * дрожит, а винт на предельной скорости не раскачивает корабль. Чей блок что делает, говорят один раз: {@link Devices#define} или датапаком.
 *
 * <p>Описания неизменяемы, и одинаковые равны: их можно хранить, сравнивать и отдавать сколько угодно раз.
 */
@ApiStatus.NonExtendable
public interface Device {
	/** Несколько сразу: двигатель, который ещё и крыло. {@code null} — сейчас ничего, но место за ним остаётся, см. {@link Devices#force}. */
	static Device all(@Nullable Device... devices) {
		return Several.of(devices);
	}
}
