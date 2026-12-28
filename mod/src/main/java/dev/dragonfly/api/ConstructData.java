package dev.dragonfly.api;

import com.mojang.serialization.Codec;
import dev.dragonfly.construct.Datum;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.Nullable;

/**
 * Свои данные на конструкции: счётчик, владелец, запас топлива.
 *
 * <pre>{@code
 * public static final ConstructData<Integer> HITS = ConstructData.create(Identifier.fromNamespaceAndPath("mymod", "hits"), Codec.INT, 0);
 *
 * ship.set(HITS, ship.get(HITS) + 1);
 * }</pre>
 *
 * <p>Сохраняются вместе с конструкцией. Мод сняли — данные полежат и дождутся его. Описывать — один раз, в поле {@code static final}, на сервере
 * и у игрока одинаково.
 *
 * <p>Значение должно быть неизменяемым: число, строка, запись. Чтобы поменять список, запишите новый — о перемене внутри старого никто не узнает.
 *
 * @param <T> что хранится
 */
@ApiStatus.NonExtendable
public interface ConstructData<T> {
	/**
	 * @param usual что там, где ничего не записано; можно и {@code null}. Записать его — всё равно что стереть
	 */
	static <T> ConstructData<T> create(Identifier id, Codec<T> codec, @Nullable T usual) {
		return Datum.create(id, codec, usual);
	}

	/** Их видят и игроки, которые видят конструкцию. */
	ConstructData<T> shown(StreamCodec<? super RegistryFriendlyByteBuf, T> codec);

	/** Кусок, который отвалится, получит копию. Иначе всё остаётся у целого. */
	ConstructData<T> inherited();

	Identifier id();

	@Nullable T usual();
}
