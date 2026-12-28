package dev.dragonfly.settings;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Файл настроек: строка — {@code имя=значение}, пояснения — после решётки. Меняется в нём только нужная строка: порядок, свои пояснения человека и
 * настройки, которых эта сборка не знает, остаются как были. Поэтому же ошибка в одной строке не портит остальных.
 */
final class Store {
	private static final Logger LOGGER = LogUtils.getLogger();

	final Path file;
	private final List<String> lines = new ArrayList<>();

	Store(Path file) {
		this.file = file;
		if (Files.exists(file)) {
			try {
				// Блокнот ставит в начало метку порядка байтов, а чужая кодировка пояснений не повод забыть настройки
				String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
				lines.addAll(List.of((text.startsWith("\uFEFF") ? text.substring(1) : text).stripTrailing().split("\\R", -1)));
			} catch (IOException refused) {
				LOGGER.warn("Настройки {} не прочитались, беру обычные: {}", file, refused.toString());
			}
		}
	}

	private int find(String name) {
		for (int i = 0; i < lines.size(); i++) {
			String line = lines.get(i).strip();
			int equals = line.indexOf('=');
			if (equals > 0 && line.charAt(0) != '#' && line.substring(0, equals).strip().equals(name)) {
				return i;
			}
		}
		return -1;
	}

	/** {@code null} — такой строки нет. */
	synchronized @Nullable String get(String name) {
		int at = find(name);
		return at < 0 ? null : lines.get(at).substring(lines.get(at).indexOf('=') + 1).strip();
	}

	/** @param about чем пояснить строку, если её ещё нет */
	synchronized void set(String name, String value, List<String> about) {
		int at = find(name);
		String line = name + "=" + value;
		if (at >= 0) {
			lines.set(at, line);
			return;
		}
		if (!lines.isEmpty() && !lines.getLast().isBlank()) {
			lines.add("");
		}
		about.forEach(one -> lines.add("# " + one));
		lines.add(line);
	}

	/** Пишет рядом и подменяет: если погаснет свет, на диске останется или прежний файл, или новый, но не половина. */
	synchronized void save() {
		Path fresh = file.resolveSibling(file.getFileName() + ".new");
		try {
			Files.createDirectories(file.getParent());
			Files.writeString(fresh, String.join("\n", lines) + "\n");
			try {
				Files.move(fresh, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException simple) {
				Files.move(fresh, file, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException refused) {
			LOGGER.warn("Настройки {} не записались: {}", file, refused.toString());
		}
	}
}
