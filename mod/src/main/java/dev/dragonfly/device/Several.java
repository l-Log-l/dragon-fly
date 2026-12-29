package dev.dragonfly.device;

import dev.dragonfly.api.device.Device;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Несколько устройств одного блока. На месте {@code null} сейчас ничего, но номера у остальных от этого не меняются. */
public record Several(List<@Nullable Fitting> all) implements Device {
	/** У движка на номер — один байт. */
	private static final int MOST = 255;

	public static Several of(@Nullable Device... devices) {
		List<@Nullable Fitting> all = new ArrayList<>();
		for (Device device : devices) {
			switch (device) {
				case null -> all.add(null);
				case Fitting one -> all.add(one);
				case Several more -> all.addAll(more.all);
				default -> throw new IllegalArgumentException("Такого устройства Dragon Fly не знает: " + device.getClass().getName()
						+ ". Описания берут у Thrust, Wing, Gyro, Helm, Ballast и Surface");
			}
		}
		if (all.size() > MOST) {
			throw new IllegalArgumentException("Устройств у одного блока — " + all.size() + ", а можно не больше " + MOST);
		}
		return new Several(Collections.unmodifiableList(all));
	}
}
