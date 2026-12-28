package dev.dragonfly.construct;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import java.util.Locale;

/** Перечисления на диске — по именам: порядок в них ещё может смениться. */
final class Names {
	private Names() {
	}

	static <E extends Enum<E>> Codec<E> codec(E[] all) {
		return Codec.STRING.comapFlatMap(name -> {
			for (E one : all) {
				if (one.name().toLowerCase(Locale.ROOT).equals(name)) {
					return DataResult.success(one);
				}
			}
			return DataResult.error(() -> "Незнакомое имя: " + name);
		}, one -> one.name().toLowerCase(Locale.ROOT));
	}
}
