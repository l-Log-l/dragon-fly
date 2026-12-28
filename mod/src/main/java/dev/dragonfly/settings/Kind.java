package dev.dragonfly.settings;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder;
import org.jspecify.annotations.Nullable;

/** Вид значения: как его записать, прочитать и в каких пределах держать. */
public sealed interface Kind<T> {
	/** Так оно выглядит в файле, в команде и по сети. */
	default String write(T value) {
		return value.toString();
	}

	/** {@code null} — это вообще не значение. */
	@Nullable T read(String text);

	/** Ближайшее из годных. */
	default T fit(T value) {
		return value;
	}

	/** Что сюда можно вписать. */
	String range();

	/** Правило игры с такими же значениями. */
	GameRuleBuilder<T> rule(T usual);

	/** Да или нет. */
	record Toggle() implements Kind<Boolean> {
		@Override
		public @Nullable Boolean read(String text) {
			return switch (text) {
				case "true" -> true;
				case "false" -> false;
				default -> null;
			};
		}

		@Override
		public String range() {
			return "true, false";
		}

		@Override
		public GameRuleBuilder<Boolean> rule(Boolean usual) {
			return GameRuleBuilder.forBoolean(usual);
		}
	}

	/** Целое число. */
	record Number(int least, int most) implements Kind<Integer> {
		@Override
		public @Nullable Integer read(String text) {
			try {
				return Integer.valueOf(text);
			} catch (NumberFormatException not) {
				return null;
			}
		}

		@Override
		public Integer fit(Integer value) {
			return Math.clamp(value, least, most);
		}

		@Override
		public String range() {
			return least + "…" + most;
		}

		@Override
		public GameRuleBuilder<Integer> rule(Integer usual) {
			return GameRuleBuilder.forInteger(usual).range(least, most);
		}
	}

	/** Доля от 0 до 1. Точнее тысячной не бывает: иначе в файле вышло бы 0.30000000000000004. */
	record Part() implements Kind<Double> {
		@Override
		public @Nullable Double read(String text) {
			try {
				double value = Double.parseDouble(text);
				return Double.isFinite(value) ? fit(value) : null;
			} catch (NumberFormatException not) {
				return null;
			}
		}

		@Override
		public Double fit(Double value) {
			return Math.round(Math.clamp(value, 0, 1) * 1000) / 1000.0;
		}

		@Override
		public String range() {
			return "0…1";
		}

		@Override
		public GameRuleBuilder<Double> rule(Double usual) {
			return GameRuleBuilder.forDouble(usual).range(0.0, 1.0);
		}
	}

	/** Одно из перечисления. */
	record Choice<E extends Enum<E>>(Class<E> all) implements Kind<E> {
		@Override
		public String write(E value) {
			return value.name().toLowerCase(Locale.ROOT);
		}

		@Override
		public @Nullable E read(String text) {
			for (E one : all.getEnumConstants()) {
				if (write(one).equals(text)) {
					return one;
				}
			}
			return null;
		}

		@Override
		public String range() {
			return Arrays.stream(all.getEnumConstants()).map(this::write).collect(Collectors.joining(", "));
		}

		@Override
		public GameRuleBuilder<E> rule(E usual) {
			return GameRuleBuilder.forEnum(usual);
		}
	}
}
