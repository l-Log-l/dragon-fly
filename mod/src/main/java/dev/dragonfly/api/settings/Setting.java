package dev.dragonfly.api.settings;

import java.util.function.Consumer;
import net.minecraft.resources.Identifier;

/**
 * Настройка. Её значение всегда годное: того вида и в тех пределах, в каких её описали. Читать его ничего не стоит, это поле в памяти.
 *
 * @param <T> {@link Boolean}, {@link Integer}, {@link Double} или перечисление
 */
public interface Setting<T> {
	Identifier id();

	/** Что действует сейчас: у настройки мира и сервера — там, где игрок находится, а в главном меню — обычное значение. */
	T get();

	/** С чего начинают. */
	T usual();

	/**
	 * Зовёт {@code work} при каждой перемене, в том числе при входе в мир, где настройка другая. Настройки мира и сервера меняет поток сервера,
	 * а у игрока в гостях — поток игры.
	 */
	Setting<T> then(Consumer<T> work);
}
